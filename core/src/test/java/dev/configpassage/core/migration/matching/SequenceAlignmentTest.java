package dev.configpassage.core.migration.matching;

import dev.configpassage.core.yaml.YamlDocument;
import dev.configpassage.core.yaml.YamlKeys;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/** Проверяет однозначность сопоставлений и различие между заменой, добавлением и перестановкой. */
class SequenceAlignmentTest {
    /** Уникальный id сохраняет пару при изменённом имени, разные id остаются отдельными элементами. */
    @Test
    void matchesByIdAcrossMoves() {
        assertLinks("[{id: 2, name: A}, {id: 3, name: B}]", "[{id: 1, name: A}, {id: 2, name: B}]", 1, -1);
        assertLinks("[{id: '2'}]", "[{id: 2}]", -1);
    }

    /** При повторе id выбирается уникальное имя. Без него сравниваются значения, потом позиции. */
    @Test
    void fallsBackToNameThenToValue() {
        assertLinks("[{id: 1, name: B}, {id: 1, name: A}]", "[{id: 2, name: A}, {id: 3, name: B}]", 1, 0);
        assertLinks("[{name: A, x: 1}, {name: A, x: 2}]", "[{name: A, x: 2}, {name: A, x: 1}]", 1, 0);
    }

    /** Равные повторы связываются в порядке вхождений. У чисел и строк разные YAML-типы. */
    @Test
    void preservesDuplicateOccurrencesAndTypes() {
        assertLinks("[1, '1', 1, 1]", "['1', 1, 1]", 1, 0, 2, -1);
        assertLinks("[null, [a, b], {b: 2, a: 1}]", "[{a: 1, b: 2}, null, [a, b]]", 1, 2, 0);
    }

    /** У соседних совпадений отличающийся элемент сопоставляется по позиции, остальные остаются новыми. */
    @Test
    void matchesBetweenCorrespondingBoundariesOnly() {
        assertLinks("[start, new, extra, end]", "[start, old, end]", 0, 1, -1, 2);
        assertLinks("[new, anchor]", "[anchor, old]", -1, 0);
        assertLinks("[[a, 2], tail]", "[[a, 1], tail]", 0, 1);
        assertLinks("[n1, n2]", "[o1, o2, o3]", 0, 1);
    }

    /** Одинаковое содержимое YAML не должно вытеснить JS со значением конкретного контура и наоборот. */
    @Test
    void matchesEmbeddedDocumentsByLanguageBeforeContents() {
        String script = "- |\n  window.cfg = {port: 80};\n";
        String yaml = "- |\n  port: 80\n";
        String localScript = script.replace("80", "81");
        String localYaml = yaml.replace("80", "82");

        assertLinks(script, yaml + localScript, 1);
        assertLinks(yaml, script + localYaml, 1);
        assertLinks(script + yaml + "- port: 80\n", localYaml + "- port: 80\n" + localScript, 2, 0, 1);
    }

    /** Неразбираемый скрипт остаётся текстом цели, даже если его сосед содержит встроенный YAML. */
    @Test
    void keepsOpaqueScriptNextToEmbeddedYaml() {
        String yaml = "- |\n  port: 80\n";
        String reference = "- |\n  window.cfg = {port: 80};\n" + yaml;
        assertLinks(reference, "- |\n  window.cfg = {port: env.PORT};\n" + yaml, 0, 1);
        assertLinks(reference, "- |\n  window.cfg = loadSettings();\n" + yaml, 0, 1);
    }

    /** Для пустых списков результат содержит только новые элементы либо сам пуст. */
    @Test
    void handlesEmptyLists() {
        assertLinks("[a, b]", "[]", -1, -1);
        assertLinks("[]", "[a, b]");
    }

    /** Сравнивает два текстовых списка и проверяет индексы соответствий в порядке эталона. */
    private static void assertLinks(String reference, String target, int... expected) {
        Runnable check = () -> {};
        List<YamlDocument.Node> left = YamlDocument.parse(reference, check).root.children();
        List<YamlDocument.Node> right = YamlDocument.parse(target, check).root.children();
        assertArrayEquals(expected, SequenceAlignment.match(left, right, new YamlKeys(), check));
    }
}
