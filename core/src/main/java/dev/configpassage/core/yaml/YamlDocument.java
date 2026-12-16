package dev.configpassage.core.yaml;

import dev.configpassage.core.enums.Kind;
import java.util.List;
import java.util.Objects;
import org.snakeyaml.engine.v2.common.ScalarStyle;
import org.snakeyaml.engine.v2.events.CommentEvent;
import org.snakeyaml.engine.v2.nodes.Tag;

/** Дерево одного YAML-документа с типами значений, комментариями и координатами узлов. */
public final class YamlDocument {
    /**
     * Синтаксическое вхождение в документе. У отображения дети чередуются парами «ключ, значение», у
     * списка идут в исходном порядке.
     */
    public static final class Node {
        /** Форма значения: скаляр, отображение или список. */
        public final Kind kind;
        /** Полное имя YAML-типа, используемое при сравнении и повторной печати. */
        public final String tag;
        /** Текст скаляра. У коллекции содержимое представлено дочерними узлами. */
        public final String value;
        /** Номер исходной строки, начиная с единицы. */
        public final int line;
        List<Node> children = List.of();
        ScalarStyle style = ScalarStyle.PLAIN;
        List<CommentEvent> before = List.of(), footer = List.of();
        CommentEvent inline;
        int start, end, column, commentEnd, entryLine;
        YamlSpacing spacing = YamlSpacing.NONE;
        String flowBreak, closingBreak;
        boolean flow;

        /**
         * Создаёт узел до того, как парсер привяжет к нему детей и смещения.
         * @param kind синтаксический вид узла
         * @param tag полный YAML-тег
         * @param value текст скаляра или пустая строка для коллекции
         * @param line номер строки начала узла, начиная с единицы
         */
        Node(Kind kind, String tag, String value, int line) {
            this.kind = kind;
            this.tag = tag;
            this.value = value;
            this.line = line;
        }

        /** {@return дети коллекции в исходном порядке или пустой список у скаляра} */
        public List<Node> children() {
            return children;
        }

        /** {@return использует ли исходный скаляр блочный стиль YAML, литеральный или свёрнутый} */
        boolean blockScalar() {
            return style == ScalarStyle.LITERAL || style == ScalarStyle.FOLDED;
        }

        /** {@return записана ли строка литеральным блоком YAML с индикатором |} */
        public boolean isLiteralString() {
            return style == ScalarStyle.LITERAL && Tag.STR.getValue().equals(tag);
        }

        /**
         * Создаёт строку, при необходимости выбирая кавычки для обратимого сохранения в YAML.
         * Например, введённый текст {@code false} должен остаться строкой при следующем чтении.
         *
         * @param text дословное содержимое новой строки
         * @return строковый узел, готовый к печати
         */
        public static Node string(String text) {
            Node node = new Node(Kind.SCALAR, Tag.STR.getValue(), Objects.requireNonNull(text), 1);
            if (!Tag.STR.equals(YamlScalars.SCHEMA.getScalarResolver().resolve(text, true)) || text.contains("\n"))
                node.style = ScalarStyle.DOUBLE_QUOTED;
            return node;
        }

        /** Создаёт литеральную строку из текста без повторного разбора его как внешнего YAML. */
        public static Node literal(String text) {
            Node node = string(text);
            node.style = ScalarStyle.LITERAL;
            return node;
        }

        /** Меняет только тело строки, перенося комментарии поля цели. При том же тексте сохраняет исходный узел. */
        public Node withLiteralText(String text) {
            if (isLiteralString() && value.equals(text)) return this;
            Node result = literal(text).withFieldComments(this);
            result.spacing = spacing;
            return result;
        }

        /** При вставке самостоятельного значения его внешний отступ и перенос задаёт место в эталоне. */
        public Node atPositionOf(Node source) {
            Node result = new Node(this, children, this);
            result.spacing = source.spacing;
            result.flowBreak = source.flowBreak;
            return result;
        }

        /** Сравнивает только интервалы и отступы, которые можно перенести, не меняя тип значения. */
        public boolean needsSpacing(Node source) {
            if (source == null) return false;
            if (flowBreak != null && source.flowBreak != null && !flowBreak.equals(source.flowBreak)) return true;
            if (flow && source.flow && !children.isEmpty() && !Objects.equals(closingBreak, source.closingBreak)) return true;
            return useBlock(source) || !spacing.equals(spacingFrom(source));
        }

        /** У многострочной коллекции эталона отступы применимы и к исходно компактной записи цели. */
        private boolean useBlock(Node source) {
            return flow && !source.flow && !children.isEmpty() && !source.children.isEmpty() && kind == source.kind;
        }

        /** Собственный отступ переносится только между блоками одной формы. */
        private YamlSpacing spacingFrom(Node source) {
            if (useBlock(source) || blockScalar() && source.blockScalar()) return source.spacing;
            return spacing.following(source.spacing, !before.isEmpty());
        }

        /** Переносит оформление эталона на отдельную копию, не изменяя исходное дерево или комментарии. */
        public Node withSpacing(Node source) {
            if (!needsSpacing(source)) return this;
            Node result = new Node(this, children, this);
            if (useBlock(source)) result.flow = false;
            result.spacing = spacingFrom(source);
            result.flowBreak = source.flowBreak;
            result.closingBreak = source.closingBreak;
            return result;
        }

        /** {@return последний узел в порядке печати, от которого зависит граница с окончанием файла} */
        Node lastLeaf() {
            Node last = this;
            while (!last.children.isEmpty()) last = last.children.getLast();
            return last;
        }

        /** Заменяет детей в порядке миграции, сохраняя оформление и комментарии исходной коллекции. */
        public Node withChildren(List<Node> contents) {
            return new Node(this, List.copyOf(contents), this);
        }

        /** Подставляет значение со своими внутренними комментариями и внешними комментариями поля цели. */
        public Node withFieldComments(Node original) {
            return original == null || original == this ? this : new Node(this, children, original);
        }

        /** Копирует оформление для печати. Смещения в исходном файле принадлежат только разобранным узлам. */
        private Node(Node content, List<Node> children, Node field) {
            this(content.kind, content.tag, content.value, content.line);
            this.children = children;
            style = content.style;
            spacing = content.spacing;
            flowBreak = content.flowBreak;
            closingBreak = content.closingBreak;
            flow = content.flow;
            footer = content.footer;
            before = field.before;
            inline = field.inline;
        }
    }

    /**
     * Ошибка YAML с координатами от единицы. Сообщение предназначено для показа рядом с файлом и может
     * описывать как синтаксис, так и некорректный ключ.
     */
    public static final class Problem extends RuntimeException {
        public final int line;
        public final int column;

        /**
         * Связывает диагностическое сообщение с местом в исходном потоке.
         * @param line номер строки от единицы
         * @param column номер столбца от единицы
         * @param reason описание причины для пользователя
         */
        Problem(int line, int column, String reason) {
            super(reason);
            this.line = line;
            this.column = column;
        }

        /** {@return ошибка с названием файла или путём ручного значения и координатами причины} */
        public IllegalArgumentException at(String location) {
            return new LocatedProblem(location, this);
        }
    }

    /** Ошибка конкретного документа. Имя и координаты можно показать отдельно, не разбирая текст сообщения. */
    public static final class LocatedProblem extends IllegalArgumentException {
        public final String location;
        public final Problem problem;

        /** Сохраняет исходную ошибку, чтобы вместо названия стороны можно было подставить имя контура. */
        private LocatedProblem(String location, Problem problem) {
            super(location + " · строка " + problem.line + ", столбец " + problem.column + " · " + problem.getMessage(), problem);
            this.location = location;
            this.problem = problem;
        }
    }

    /** Корень документа или Java null для файла без значений, в том числе с одними комментариями. */
    public final Node root;

    /** Сохраняет корень разобранного файла вместе с оформлением. */
    YamlDocument(Node root) {
        this.root = root;
    }

    /**
     * Разбирает один YAML-документ со строковыми ключами и проверяет его структуру.
     * @param text полное содержимое файла
     * @param checkCancelled проверка отмены на каждом событии парсера
     * @throws Problem при ошибке синтаксиса, повторе ключа или неподдерживаемой конструкции
     * @return разобранный документ, в том числе пустой
     */
    public static YamlDocument parse(String text, Runnable checkCancelled) {
        return new YamlParser(text).parse(checkCancelled);
    }

    /** Добавляет к диагностике название контура или путь вручную редактируемого параметра. */
    public static YamlDocument parse(String location, String text, Runnable check) {
        try {
            return parse(text, check);
        } catch (Problem error) {
            throw error.at(location);
        }
    }
}
