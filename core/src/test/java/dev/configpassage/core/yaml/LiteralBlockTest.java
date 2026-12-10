package dev.configpassage.core.yaml;

import dev.configpassage.core.yaml.YamlDocument.Node;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.snakeyaml.engine.v2.nodes.Tag;

import static org.junit.jupiter.api.Assertions.*;

/** Проверяет литеральные строки на границе между содержимым поля и оформлением внешнего документа. */
class LiteralBlockTest {
    /** Форма | сохраняет обычный, дополнительный или отсутствующий LF даже на последней строке файла. */
    @Test
    void preservesLiteralAndItsChompingAtEndOfFile() {
        for (String yaml : List.of("script: old", "script: old\n", "script: old\n\n# footer\n", "{script: old}")) {
            for (String value : List.of("first\n  second", "  first\n\n  second\n", "first\n\n", "\n")) {
                String output = replace(yaml, value);
                Node scalar = script(output);
                assertTrue(scalar.isLiteralString(), output);
                assertEquals(value, scalar.value);
                if (yaml.contains("# footer")) assertTrue(output.contains("# footer"));
            }
        }
    }

    /** Ручной текст сохраняется строкой даже с табуляцией, концевыми пробелами и похожими на YAML значениями. */
    @Test
    void keepsOpaqueTextAndWhitespace() {
        String source = "script: |- # deploy step\n  previous\n";

        for (String value : List.of("", "null", "printf '  %s'\n\treturn 1  \n", "[enabled]\nmode = safe\n")) {
            String output = replace(source, value);
            Node result = script(output);
            assertTrue(result.isLiteralString(), output);
            assertEquals(Tag.STR.getValue(), result.tag);
            assertEquals(value, result.value);
            assertTrue(output.contains("# deploy step"));
        }
    }

    /** Проверяет, что повторное чтение корня, элемента списка или поля оставляет доступным блочный режим. */
    @Test
    void retainsLiteralStyleForWhitespaceAtEveryLevel() {
        for (String text : List.of("", " ", "\tline", "   \n", "  first \n\n\tsecond  ", "last \n\n", "\n\n\t", "📝\u2028  line\u2029  tab\t")) {
            Node literal = Node.literal(text);
            Node list = YamlDocument.parse("[old]", () -> {}).root.withChildren(List.of(literal));
            for (Node root : List.of(literal, list)) {
                String yaml = YamlLayout.fragment(root, () -> {});
                Node parsed = YamlDocument.parse(yaml, () -> {}).root;
                Node item = root == literal ? parsed : parsed.children().getFirst();
                assertTrue(item.isLiteralString(), yaml);
                assertEquals(text, item.value, yaml);
            }
            String target = "script: old\n# another field\nnext: true\n";
            String yaml = replace(target, text);
            assertTrue(script(yaml).isLiteralString(), yaml);
            assertEquals(text, script(yaml).value, yaml);
            assertTrue(yaml.contains("# another field\nnext: true"), yaml);
        }
    }

    /** Независимое изменение соседа оставляет два старых блока пригодными для следующего сравнения. */
    @Test
    void preservesExistingBlocksOnSiblingEdit() {
        String target = "script: old\nother: |+ # shell\n  line  \n  \techo done\n\nthird: |2-\n    end  \n";
        String yaml = replace(target, "new");
        Map<String, YamlKeys.Entry> updated = YamlKeys.entries(YamlDocument.parse(yaml, () -> {}).root);

        assertTrue(updated.get("other").value().isLiteralString(), yaml);
        assertTrue(updated.get("third").value().isLiteralString(), yaml);
        assertEquals("line  \n\techo done\n\n", updated.get("other").value().value);
        assertEquals("  end  ", updated.get("third").value().value);
        assertTrue(yaml.contains("# shell"), yaml);
    }

    /** CR и непечатные управляющие символы сохраняются за счёт экранирования в кавычках. */
    @Test
    void quotesValuesRequiringEscapes() {
        for (String text : List.of("raw \r\n\t", "\u0007\t", "\u0085\n\t\u0085")) {
            Node parsed = script(replace("script: old", text));
            assertFalse(parsed.isLiteralString());
            assertEquals(text, parsed.value);
        }
    }

    /** Только | обозначает литеральную строку, а замена на тот же текст сохраняет идентичность узла. */
    @Test
    void distinguishesLiteralFromOtherStringStyles() {
        Node literal = script("script: |2-\n    first\n    second\n");

        assertTrue(literal.isLiteralString());
        assertSame(literal, literal.withLiteralText(literal.value));

        for (String yaml : List.of("script: >\n  first\n", "script: 'null'", "script: null"))
            assertFalse(script(yaml).isLiteralString());
        assertTrue(Node.literal("").isLiteralString());
    }

    /** Заменяет единственное поле через тот же путь печати, что используется в предпросмотре. */
    private static String replace(String yaml, String text) {
        YamlDocument document = YamlDocument.parse(yaml, () -> {});
        List<Node> fields = new ArrayList<>(document.root.children());
        fields.set(1, fields.get(1).withLiteralText(text));
        return new YamlLayout(yaml, document).replaceRoot(document.root.withChildren(fields), () -> {});
    }

    /** {@return скаляр тестового поля внешнего YAML после обычного разбора} */
    private static Node script(String yaml) {
        return YamlKeys.entries(YamlDocument.parse(yaml, () -> {}).root).get("script").value();
    }
}
