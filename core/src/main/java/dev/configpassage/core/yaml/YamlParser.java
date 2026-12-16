package dev.configpassage.core.yaml;

import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlDocument.Problem;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import org.snakeyaml.engine.v2.api.LoadSettings;
import org.snakeyaml.engine.v2.api.lowlevel.Parse;
import org.snakeyaml.engine.v2.comments.CommentType;
import org.snakeyaml.engine.v2.common.ScalarStyle;
import org.snakeyaml.engine.v2.events.AliasEvent;
import org.snakeyaml.engine.v2.events.CollectionEndEvent;
import org.snakeyaml.engine.v2.events.CollectionStartEvent;
import org.snakeyaml.engine.v2.events.CommentEvent;
import org.snakeyaml.engine.v2.events.DocumentEndEvent;
import org.snakeyaml.engine.v2.events.DocumentStartEvent;
import org.snakeyaml.engine.v2.events.Event;
import org.snakeyaml.engine.v2.events.MappingStartEvent;
import org.snakeyaml.engine.v2.events.NodeEvent;
import org.snakeyaml.engine.v2.events.ScalarEvent;
import org.snakeyaml.engine.v2.events.SequenceStartEvent;
import org.snakeyaml.engine.v2.exceptions.Mark;
import org.snakeyaml.engine.v2.exceptions.MarkedYamlEngineException;
import org.snakeyaml.engine.v2.exceptions.YamlEngineException;
import org.snakeyaml.engine.v2.nodes.Tag;

/** Собирает дерево одного документа из событий SnakeYAML, привязывая к узлам координаты и комментарии. */
final class YamlParser {
    private static final LoadSettings SETTINGS = LoadSettings.builder().setSchema(YamlScalars.SCHEMA).setParseComments(true).build();

    private final Deque<Node> parents = new ArrayDeque<>();
    private final Deque<CommentEvent> pendingComments = new ArrayDeque<>();
    private final String text;
    private final TemplateInput templates;
    private int codePointIndex, utf16Offset;
    private boolean documentStarted;
    private Node root, previous;
    private CommentEvent inline;

    /** Готовит преобразование координат исходного файла в индексы Java-строки. */
    YamlParser(String text) {
        templates = new TemplateInput(text);
        this.text = templates.masked;
    }

    /** Переводит индекс кодовой точки SnakeYAML в смещение UTF-16 от сохранённой позиции. */
    private int offsetOf(Mark mark) {
        int markIndex = mark.getIndex();
        utf16Offset = text.offsetByCodePoints(utf16Offset, markIndex - codePointIndex);
        codePointIndex = markIndex;
        return utf16Offset;
    }

    /** Разбирает ровно один документ. Проверяет отмену на каждом событии и сообщает координаты ошибки.
     * Пустой файл представлен отсутствующим корнем, даже если содержит комментарии.
     */
    YamlDocument parse(Runnable checkCancelled) {
        try {
            for (Event event : new Parse(SETTINGS).parseString(text)) {
                checkCancelled.run();
                if (!attachInline(event)) accept(event);
            }
        } catch (MarkedYamlEngineException ex) {
            throw syntaxError(ex);
        } catch (YamlEngineException ex) {
            throw new Problem(1, 1, "Не удалось разобрать YAML-поток");
        }

        return new YamlDocument(root);
    }

    /** Направляет события парсера в обработчики узлов, комментариев и границ коллекций. */
    private void accept(Event event) {
        switch (event) {
            case DocumentStartEvent start -> {
                int line = start.getStartMark().orElseThrow().getLine() + 1;
                if (documentStarted) throw new Problem(line, 1, "Поддерживается один YAML-документ на файл");
                if (!start.getTags().isEmpty()) throw new Problem(line, 1, "Директивы тегов YAML не поддерживаются");
                documentStarted = true;
            }
            case DocumentEndEvent ignored -> previous = null;
            case CollectionEndEvent end -> closeCollection(end);
            case CommentEvent comment -> addComment(comment);
            case NodeEvent start -> addNode(start);
            default -> { }
        }
    }

    /**
     * SnakeYAML отдаёт комментарий заголовка | или > раньше самого скаляра. У такого скаляра
     * начало левее комментария. У корня между ними также бывает событие начала документа.
     * @return обработано ли текущее событие вместе с отложенным комментарием
     */
    private boolean attachInline(Event event) {
        if (inline == null || event instanceof DocumentStartEvent) return false;
        boolean header = event instanceof ScalarEvent
                && event.getStartMark().orElseThrow().getIndex() < inline.getStartMark().orElseThrow().getIndex();
        if (header) addNode((ScalarEvent) event);
        if (previous != null) previous.inline = inline;
        inline = null;
        return header;
    }

    /** Блочные пояснения ожидают следующий узел. Владелец строчного станет известен через одно событие. */
    private void addComment(CommentEvent comment) {
        if (comment.getCommentType() == CommentType.BLANK_LINE) return;
        int start = offsetOf(comment.getStartMark().orElseThrow());
        String value = templates.read(comment.getValue(), start);
        if (!value.equals(comment.getValue()))
            comment = new CommentEvent(comment.getCommentType(), value, comment.getStartMark(), comment.getEndMark());

        if (comment.getCommentType() != CommentType.IN_LINE) {
            if (root != null) pendingComments.add(comment);
        } else if (root != null && previous == null) {
            // После конца документа принимаем только комментарий на строке скаляра, не на строке маркера «...».
            if (root.kind == Kind.SCALAR && !root.blockScalar() && start < YamlLayout.lineEnd(text, root.end))
                root.inline = comment;
        } else inline = comment;
    }

    /** Фиксирует детей и конец коллекции, проверяя дубликаты ключей после чтения всех пар. */
    private void closeCollection(CollectionEndEvent end) {
        Node node = parents.pop();
        node.children = List.copyOf(node.children);
        if (node.kind == Kind.MAP) YamlKeys.entries(node);
        if (!pendingComments.isEmpty()) attachFooter(node);
        Node parent = parents.peek();
        if (parent != null) parent.commentEnd = Math.max(parent.commentEnd, node.commentEnd);
        node.end = offsetOf(end.getEndMark().orElseThrow());
        if (node.flow) node.closingBreak = YamlSpacing.flowBreak(text, node.end - 1);
        previous = node;
    }

    /** Забирает хвостовые комментарии на уровне вложенности коллекции. Менее вложенные
     * комментарии остаются для родителя, в том числе после нескольких закрывающихся коллекций.
     */
    private void attachFooter(Node node) {
        List<CommentEvent> footer = new ArrayList<>();

        while (!pendingComments.isEmpty()) {
            Mark start = pendingComments.getFirst().getStartMark().orElseThrow();
            // Список без дополнительного отступа и следующий ключ словаря находятся в одной колонке.
            if (!node.flow && (parents.isEmpty() || start.getColumn() < node.column
                    || start.getColumn() <= parents.peek().column)) break;
            footer.add(pendingComments.removeFirst());
        }
        node.footer = List.copyOf(footer);
        if (!footer.isEmpty()) node.commentEnd = offsetOf(footer.getLast().getEndMark().orElseThrow());
    }

    /** Добавляет к узлу оформление исходного файла, проверяет ключ и присоединяет узел к родителю. */
    private void addNode(NodeEvent event) {
        Mark start = event.getStartMark().orElseThrow();
        int offset = offsetOf(start);
        Node node = readNode(event, start, offset);
        node.start = offset;
        node.end = offsetOf(event.getEndMark().orElseThrow());
        node.column = start.getColumn();
        node.before = List.copyOf(pendingComments);
        pendingComments.clear();
        Node parent = parents.peek();
        node.spacing = YamlSpacing.read(text, node, parent);
        if (parent == null) root = node;
        else {
            if (parent.flow) node.flowBreak = YamlSpacing.flowBreak(text, offset);
            if (parent.kind == Kind.MAP && parent.children.size() % 2 == 0) validateKey(node, start);
            parent.children.add(node);
        }
        if (node.kind != Kind.SCALAR) parents.push(node);
        previous = node;
    }

    /** Возвращает скаляр с типом Core Schema либо пустую коллекцию для последующих детей.
     * Якоря, ссылки и явные теги отвергаются в позиции исходного события.
     */
    private Node readNode(NodeEvent event, Mark start, int offset) {
        int line = start.getLine() + 1;
        int column = start.getColumn() + 1;
        if (event instanceof AliasEvent || event.getAnchor().isPresent())
            throw new Problem(line, column, "Якоря и ссылки YAML не поддерживаются");
        if (event instanceof ScalarEvent scalar && scalar.getTag().isPresent()
                || event instanceof CollectionStartEvent collection && collection.getTag().isPresent())
            throw new Problem(line, column, "Явные теги YAML не поддерживаются");
        return switch (event) {
            case ScalarEvent scalar -> YamlScalars.read(scalar, templates.scalar(scalar, offset), line);
            case MappingStartEvent map -> collection(map, Kind.MAP, Tag.MAP, line);
            case SequenceStartEvent list -> collection(list, Kind.LIST, Tag.SEQ, line);
            default -> throw new IllegalStateException("Неизвестное событие узла YAML");
        };
    }

    /** Разрешает строковые ключи. В кавычках имя «&lt;&lt;» остаётся обычной строкой. */
    private static void validateKey(Node key, Mark start) {
        int column = start.getColumn() + 1;
        if (key.kind != Kind.SCALAR || !Tag.STR.getValue().equals(key.tag))
            throw new Problem(key.line, column, "Поддерживаются только строковые ключи отображений");
        if (key.style == ScalarStyle.PLAIN && key.value.equals("<<"))
            throw new Problem(key.line, column, "Ключ слияния << не поддерживается");
    }

    /** Сохраняет блочный или поточный стиль коллекции и открывает список её детей. */
    private static Node collection(CollectionStartEvent event, Kind kind, Tag defaultTag, int line) {
        Node node = new Node(kind, defaultTag.getValue(), "", line);
        node.children = new ArrayList<>();
        node.flow = event.isFlow();
        return node;
    }

    /** {@return координаты ошибки SnakeYAML и пояснение, которое можно показать рядом с файлом} */
    private static Problem syntaxError(MarkedYamlEngineException ex) {
        Mark mark = ex.getProblemMark().or(() -> ex.getContextMark()).orElse(null);
        String message = Objects.toString(ex.getProblem(), "").contains("expected")
                ? "Нарушена структура YAML: проверьте отступы, разделители и закрывающие скобки"
                : "Недопустимый YAML-токен или неверное экранирование";
        return new Problem(mark == null ? 1 : mark.getLine() + 1, mark == null ? 1 : mark.getColumn() + 1, message);
    }
}
