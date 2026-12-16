package dev.configpassage.core.yaml;

import dev.configpassage.core.enums.Kind;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.snakeyaml.engine.v2.nodes.Tag;

import static org.junit.jupiter.api.Assertions.*;

/** Проверяет допустимую структуру YAML и координаты ошибок до построения плана. */
class YamlDocumentTest {
    /** Разбирает один тестовый файл с отключённой проверкой отмены. */
    private static YamlDocument parse(String text) { return YamlDocument.parse(text, () -> {}); }

    /** Вложенные коллекции сохраняют типы значений, строковые ключи и порядок элементов. */
    @Test
    void readsNestedCollectionsAndScalarTypes() {
        YamlDocument.Node root = parse("'1': [[null, true, 3, 1.2, '3']]").root;

        assertEquals(Kind.MAP, root.kind);
        List<YamlDocument.Node> values = root.children().getLast().children().getFirst().children();

        assertEquals(List.of(Tag.NULL, Tag.BOOL, Tag.INT, Tag.FLOAT, Tag.STR).stream().map(Tag::getValue).toList(),
                values.stream().map(node -> node.tag).toList());
        assertThrows(UnsupportedOperationException.class, values::clear);
        assertNull(parse("# пустой файл").root);
    }

    /** Неподдерживаемая конструкция блокирует чтение всего файла, включая корректную первую часть. */
    @Test
    void rejectsUnsupportedYamlAtItsOriginalPosition() {
        for (String invalid : List.of("---\nb: 2", "a: &name 1", "a: *name", "1: value", "null: x",
                "? [a, b]\n: value", "x: !custom {a: b}", "x: !!str 1", "<<: {a: b}", "nested: {<<: {a: b}}")) {
            YamlDocument.Problem problem = assertThrows(YamlDocument.Problem.class, () -> parse("first: 1\n" + invalid), invalid);
            assertEquals(2, problem.line, invalid);
            assertTrue(problem.column >= 1);
        }
        assertEquals("<<", parse("'<<': value").root.children().getFirst().value);
    }

    /** У явного длинного ключа сохраняется комментарий к его значению и не смещается к соседнему полю. */
    @Test
    void keepsInlineCommentOnLongKeyValueInsideList() {
        String key = "x".repeat(1100);
        String source = "- ? " + key + "\n  : prod # основное значение\n  next: stage # соседнее значение\n";
        String emitted = YamlLayout.render(parse(source).root, () -> {}, true);
        Map<String, YamlKeys.Entry> entries = YamlKeys.entries(parse(emitted).root.children().getFirst());

        assertEquals(" основное значение", entries.get(key).value().inline.getValue());
        assertEquals(" соседнее значение", entries.get("next").value().inline.getValue());
    }

    /** У литерала с табуляцией и явным ключом восстанавливаются и тело, и комментарий заголовка. */
    @Test
    void restoresBodyAndHeaderAtTheSameIndex() {
        String key = "k".repeat(1100);
        String yaml = "? " + key + "\n: |- # скрипт\n  a\tb\n  c \nnext: done # сосед\n";
        String result = YamlLayout.render(parse(yaml).root, () -> {}, true);
        Map<String, YamlKeys.Entry> values = YamlKeys.entries(parse(result).root);

        assertEquals("a\tb\nc ", values.get(key).value().value);
        assertEquals(" скрипт", values.get(key).value().inline.getValue());
        assertEquals(" сосед", values.get("next").value().inline.getValue());
    }

    /** Заголовок скаляра в списке не должен перезаписывать комментарий предыдущего элемента. */
    @Test
    void preservesBlockHeadersInListsAndAtRoot() {
        String yaml = "- old # первый\n- |- # второй\n  text\n- >- # третий\n  folded\n";
        String result = YamlLayout.render(parse(yaml).root, () -> {}, true);
        assertEquals(yaml.stripTrailing(), result);
        assertEquals("|- # корень\n  text", YamlLayout.render(parse("|- # корень\n  text").root, () -> {}, true));
    }

    /** Из-за табуляции эмиттер заменяет > на кавычки. Второй проход обязан сохранить пояснение. */
    @Test
    void keepsRootCommentAfterQuotingFoldedText() {
        String marked = "plain # значение\n... # документ\n";
        assertEquals("plain # значение", YamlLayout.render(parse(marked).root, () -> {}, true));
        assertEquals("key: plain # значение", YamlLayout.render(parse("key: " + marked).root, () -> {}, true));
        String yaml = ">- # описание\n  first\tsecond\n";
        for (int pass = 0; pass < 2; pass++) {
            yaml = YamlLayout.render(parse(yaml).root, () -> {}, true);
            assertTrue(yaml.endsWith(" # описание"), yaml);
            assertEquals("first\tsecond", parse(yaml).root.value);
        }
    }

    /** Дубликат сравнивается по строковому значению, диагностика показывает строки обоих ключей. */
    @Test
    void reportsDuplicatesAndMalformedYaml() {
        YamlDocument.Problem duplicate = assertThrows(YamlDocument.Problem.class, () -> parse("host: 1\n'host': 2"));

        assertEquals(2, duplicate.line);
        assertTrue(duplicate.getMessage().contains("1 и 2"));
        assertThrows(YamlDocument.Problem.class, () -> parse("root: [1, 2"));
    }
}
