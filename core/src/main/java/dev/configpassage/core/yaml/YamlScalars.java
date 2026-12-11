package dev.configpassage.core.yaml;

import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlDocument.Problem;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Locale;
import java.util.Optional;
import org.snakeyaml.engine.v2.common.ScalarStyle;
import org.snakeyaml.engine.v2.events.ImplicitTuple;
import org.snakeyaml.engine.v2.events.ScalarEvent;
import org.snakeyaml.engine.v2.nodes.Tag;
import org.snakeyaml.engine.v2.resolver.ScalarResolver;
import org.snakeyaml.engine.v2.schema.CoreSchema;

/** Чтение, сравнение и печать скаляров по одним правилам типов YAML Core Schema. */
final class YamlScalars {
    static final CoreSchema SCHEMA = new CoreSchema();
    private static final ScalarResolver TAGS = SCHEMA.getScalarResolver();

    /** Восстанавливает тег и стиль. Пустой некавыченный скаляр имеет тип YAML-null. */
    static Node read(ScalarEvent event, String value, int line) {
        String tag = TAGS.resolve(value, event.isPlain()).getValue();
        if (value.isEmpty() && Tag.NULL.getValue().equals(tag)) value = "null";
        Node node = new Node(Kind.SCALAR, tag, value, line);
        node.style = event.getScalarStyle();
        return node;
    }

    /** Экранирует NEL, который сбивает счётчик колонок SnakeYAML, и конечный LF свёрнутого скаляра. */
    static ScalarEvent write(Node node, boolean terminal, TemplateOutput templates) {
        boolean foldedAtEof = terminal && node.style == ScalarStyle.FOLDED && node.value.endsWith("\n");
        boolean literalWithNel = node.isLiteralString() && node.value.indexOf('\u0085') >= 0;
        ScalarStyle style = foldedAtEof || literalWithNel ? ScalarStyle.DOUBLE_QUOTED : node.style;
        ImplicitTuple implicit = new ImplicitTuple(style == ScalarStyle.PLAIN, Tag.STR.getValue().equals(node.tag));
        String value = node.blockScalar() ? node.value : templates.protect(node.value);
        return new ScalarEvent(Optional.empty(), Optional.of(node.tag), implicit, value, style);
    }

    /** Возвращает значение для сравнения внутри одного YAML-тега. Ошибка числа содержит строку узла. */
    static Object normalized(Node node) {
        if (node.tag.equals(Tag.STR.getValue())) return node.value;
        if (node.tag.equals(Tag.NULL.getValue())) return "";
        if (node.tag.equals(Tag.BOOL.getValue())) return node.value.toLowerCase(Locale.ROOT);
        try {
            if (node.tag.equals(Tag.INT.getValue())) return integer(node.value);
            return node.tag.equals(Tag.FLOAT.getValue()) ? floatingPoint(node.value) : null;
        } catch (NumberFormatException invalid) {
            throw new Problem(node.line, 1, "Неверная числовая запись значения");
        }
    }

    /** Разбирает целое произвольной точности с десятичным, шестнадцатеричным или восьмеричным основанием. */
    private static BigInteger integer(String text) {
        if (text.startsWith("0x")) return new BigInteger(text.substring(2), 16);
        if (text.startsWith("0o")) return new BigInteger(text.substring(2), 8);
        return new BigInteger(text);
    }

    /** Снимает незначащие нули с конечных чисел и канонизирует обозначения бесконечности и NaN. */
    private static Object floatingPoint(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        return switch (lower) {
            case "+.inf", ".inf" -> ".inf";
            case "-.inf", ".nan" -> lower;
            default -> new BigDecimal(text).stripTrailingZeros();
        };
    }

    /** Все операции определяются содержимым обрабатываемого скаляра. */
    private YamlScalars() {}
}
