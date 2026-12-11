package dev.configpassage.core.yaml;

import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.yaml.YamlDocument.Node;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.snakeyaml.engine.v2.api.DumpSettings;
import org.snakeyaml.engine.v2.api.lowlevel.Present;
import org.snakeyaml.engine.v2.comments.CommentType;
import org.snakeyaml.engine.v2.common.CharConstants;
import org.snakeyaml.engine.v2.common.FlowStyle;
import org.snakeyaml.engine.v2.events.CommentEvent;
import org.snakeyaml.engine.v2.events.DocumentEndEvent;
import org.snakeyaml.engine.v2.events.DocumentStartEvent;
import org.snakeyaml.engine.v2.events.Event;
import org.snakeyaml.engine.v2.events.MappingEndEvent;
import org.snakeyaml.engine.v2.events.MappingStartEvent;
import org.snakeyaml.engine.v2.events.SequenceEndEvent;
import org.snakeyaml.engine.v2.events.SequenceStartEvent;
import org.snakeyaml.engine.v2.events.StreamEndEvent;
import org.snakeyaml.engine.v2.events.StreamStartEvent;
import org.snakeyaml.engine.v2.exceptions.YamlEngineException;

/** Печатает одно дерево через события SnakeYAML. Стек посещений позволяет обойти глубоко вложенный YAML. */
final class YamlPrinter {
    private static final DumpSettings SETTINGS = DumpSettings.builder().setDumpComments(true)
            .setIndentWithIndicator(true).setIndicatorIndent(2).setSplitLines(false).build();
    private static final CommentEvent SEPARATOR =
            new CommentEvent(CommentType.BLANK_LINE, "", Optional.empty(), Optional.empty());

    /** При первом посещении ключ поля нужен для комментария к скаляру. При втором закрывается коллекция. */
    private record Visit(Node node, Node fieldKey, boolean mappingKey, boolean closing, boolean separator) {}

    private final Node root, lastNodeAtEof;
    private final boolean separateSections;
    private final Set<Node> forcedBlockStyle;
    private final TemplateOutput templates = new TemplateOutput();
    private final LiteralBodies literals = new LiteralBodies();
    private final List<Event> events = new ArrayList<>();
    private final NavigableMap<Integer, CommentEvent> deferredComments = new TreeMap<>();
    private final Deque<Visit> visits = new ArrayDeque<>();
    private int nodeIndex = -1;

    /** Выбирает стиль коллекций и находит последнее значение, если за корнем не будет перевода строки. */
    YamlPrinter(Node root, boolean followingLf, boolean separateSections) {
        this.root = root;
        this.separateSections = separateSections;
        forcedBlockStyle = YamlComments.blockCollections(root);
        lastNodeAtEof = followingLf ? null : root.lastLeaf();
    }

    /** {@return текст корня без внешних маркеров и разделительного LF. На каждом шаге проверяет отмену} */
    String render(Runnable check) {
        events.add(new StreamStartEvent());
        events.add(new DocumentStartEvent(false, Optional.empty(), Map.of()));
        visits.push(new Visit(root, null, false, false, false));

        while (!visits.isEmpty()) {
            check.run();
            Visit visit = visits.pop();
            if (visit.closing) close(visit.node);
            else open(visit);
        }
        events.add(new DocumentEndEvent(false));
        events.add(new StreamEndEvent());
        return emit(check);
    }

    /** Формирует текст, возвращает пропущенные эмиттером комментарии и убирает отступ корневого списка. */
    private String emit(Runnable check) {
        try {
            String yaml = new Present(SETTINGS).emitToString(events.iterator());
            yaml = templates.restore(yaml);
            yaml = YamlComments.restoreInline(yaml, deferredComments, check);
            yaml = literals.restore(yaml, check);
            if (root.kind == Kind.LIST && isBlockCollection(root)) yaml = yaml.replaceAll("(?dm)^  ", "");
            if (lastNodeAtEof != null && lastNodeAtEof.isLiteralString() && lastNodeAtEof.value.endsWith("\n")) return yaml;
            return yaml.endsWith("\n") ? yaml.substring(0, yaml.length() - 1) : yaml;
        } catch (YamlEngineException ex) {
            throw new IllegalArgumentException("Не удалось записать дерево YAML с комментариями", ex);
        }
    }

    /** Выводит ведущие комментарии и открывает узел. У коллекции ставит детей в стек в обратном порядке. */
    private void open(Visit visit) {
        Node node = visit.node;
        nodeIndex++;
        if (visit.separator) events.add(SEPARATOR);
        if (node != root && node.kind == Kind.LIST) events.addAll(node.footer);
        if (node.kind == Kind.SCALAR || !node.children.isEmpty()) events.addAll(node.before);
        if (isBlockCollection(node) && node.inline != null) events.add(YamlComments.withType(node.inline, CommentType.BLOCK));
        events.add(start(node, visit.mappingKey));
        if (node.kind == Kind.SCALAR) {
            inline(node, visit.fieldKey);
            return;
        }
        visits.push(new Visit(node, null, false, true, false));

        for (int i = node.children.size() - 1; i >= 0; i--) {
            boolean mappingKey = node.kind == Kind.MAP && i % 2 == 0;
            Node key = node.kind == Kind.MAP && !mappingKey ? node.children.get(i - 1) : null;
            boolean separator = separateSections && node == root && mappingKey && i > 0 && isBlockCollection(root)
                    && !keepsTrailingBreaks(node.children.get(i - 1).lastLeaf());
            visits.push(new Visit(node.children.get(i), key, mappingKey, false, separator));
        }
    }

    /** После |+ или >+ пустая строка может стать частью самого значения. */
    private static boolean keepsTrailingBreaks(Node node) {
        String value = node.value;
        int lastIndex = value.length() - 1;
        return node.blockScalar() && lastIndex >= 0 && CharConstants.LINEBR.has(value.charAt(lastIndex))
                && (lastIndex == 0 || CharConstants.LINEBR.has(value.charAt(lastIndex - 1)));
    }

    /** Завершает коллекцию. Для пустой коллекции SnakeYAML принимает комментарии только после события конца. */
    private void close(Node node) {
        if (node == root || node.kind != Kind.LIST) events.addAll(node.footer);
        events.add(node.kind == Kind.MAP ? new MappingEndEvent() : new SequenceEndEvent());
        if (node.children.isEmpty()) node.before.forEach(c -> events.add(YamlComments.withType(c, CommentType.IN_LINE)));
        if (!isBlockCollection(node)) inline(node, null);
    }

    /** Откладывает строчный комментарий корня или явного ключа, который иначе пропустил бы эмиттер. */
    private void inline(Node node, Node key) {
        if (node.inline == null) return;
        if (node == root || key != null && mayNeedExplicitKey(key)) {
            deferredComments.put(node == root ? 0 : nodeIndex, node.inline);
        } else events.add(node.inline);
    }

    /** {@return требуется ли непустой коллекции блочная запись для её оформления и комментариев} */
    private boolean isBlockCollection(Node node) {
        return !node.children.isEmpty() && (!node.flow || forcedBlockStyle.contains(node));
    }

    /** {@return может ли эмиттер записать ключ с отдельными индикаторами вопроса и двоеточия} */
    private static boolean mayNeedExplicitKey(Node key) {
        return key.value.isEmpty() || key.value.contains("\n")
                || key.value.length() + key.tag.length() >= SETTINGS.getMaxSimpleKeyLength();
    }

    /** {@return событие открытия коллекции или скаляр с его типом и стилем} */
    private Event start(Node node, boolean mappingKey) {
        Optional<String> tag = Optional.of(node.tag);
        FlowStyle flow = node.flow && !forcedBlockStyle.contains(node) ? FlowStyle.FLOW : FlowStyle.BLOCK;
        return switch (node.kind) {
            case MAP -> new MappingStartEvent(Optional.empty(), tag, true, flow);
            case LIST -> new SequenceStartEvent(Optional.empty(), tag, true, flow);
            case SCALAR -> YamlScalars.write(mappingKey ? node : literals.prepare(node, nodeIndex), node == lastNodeAtEof, templates);
        };
    }
}
