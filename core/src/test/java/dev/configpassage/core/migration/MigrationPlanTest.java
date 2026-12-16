package dev.configpassage.core.migration;

import dev.configpassage.core.migration.MigrationPlan.*;
import dev.configpassage.core.yaml.*;
import java.util.*;
import org.junit.jupiter.api.Test;

import static dev.configpassage.core.enums.Choice.*;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет ручные решения для добавлений и автоматическое сохранение или удаление остальных значений. */
class MigrationPlanTest {
    private static final Runnable CHECK = () -> {};

    /** Сравнивает типы, значения и порядок всех узлов независимо от оформления. */
    private static void assertYaml(String expected, String actual) {
        assertTrue(YamlTree.same(YamlDocument.parse(expected, CHECK).root,
                YamlDocument.parse(actual, CHECK).root), actual);
    }

    /** Новая ветка требует одного решения. Локальное поле исчезает уже в предварительном результате. */
    @Test
    void addsOneBranchKeepsExistingValueAndDeletesObsoleteBranch() {
        MigrationPlan plan = new MigrationPlan("extra: {child: [true]}\nkeep: '2'", "keep: 2\nlocal: [1, 2]\n", CHECK);

        assertEquals(List.of("$.extra"), plan.changes().stream().map(Change::path).toList());
        Preview preview = plan.preview(Map.of(), true, CHECK);

        assertEquals(1, preview.unresolved());
        assertYaml("keep: 2", preview.text());
        Map<String, Decision> decisions = Map.of("$.extra", new Decision(REFERENCE),
                "$.keep", new Decision(REFERENCE), "$.local", new Decision(REFERENCE));
        Preview ordered = plan.preview(decisions, true, CHECK);

        assertEquals(0, ordered.unresolved());
        assertYaml("extra: {child: [true]}\nkeep: 2", ordered.text());
        assertYaml("keep: 2\nextra: {child: [true]}", plan.preview(decisions, false, CHECK).text());
    }

    /** Самостоятельные удаления доступны в обоих порядках без ручного выбора. */
    @Test
    void deletesNestedKeysAndRetainsOrderAndComments() {
        String target = "# heading\nlocal: 0\nb: 8 # external\na: {y: 2, retired: true, x: 1}\n";
        MigrationPlan plan = new MigrationPlan("a: {x: 1, y: 2}\nb: 1", target, CHECK);

        assertTrue(plan.changes().isEmpty());
        Preview preview = plan.preview(Map.of(), false, CHECK);

        assertEquals(0, preview.unresolved());
        assertYaml("b: 8\na: {y: 2, x: 1}", preview.text());
        String ordered = plan.preview(Map.of(), true, CHECK).text();
        assertYaml("a: {x: 1, y: 2}\nb: 8", ordered);
        assertTrue(ordered.startsWith("# heading\n"));
        assertTrue(ordered.contains("b: 8 # external"));
    }

    /** Пустые коллекции сохраняют тип. Для списка каждое удаление подтверждается по отдельности. */
    @Test
    void keepsEmptyReferenceContainersWhenAllChildrenAreRemoved() {
        MigrationPlan plan = new MigrationPlan("fields: {}\nitems: []", "fields: {old: null}\nitems: [null, [a], {}]", CHECK);

        assertEquals(3, plan.changes().size());
        assertTrue(plan.changes().stream().allMatch(Change::removal));
        Map<String, Decision> deletions = Map.of("$.items[0]", new Decision(DELETE),
                "$.items[1]", new Decision(DELETE), "$.items[2]", new Decision(DELETE));
        for (boolean reorder : List.of(true, false)) {
            Preview preview = plan.preview(deletions, reorder, CHECK);
            assertEquals(0, preview.unresolved());
            assertYaml("fields: {}\nitems: []", preview.text());
        }
    }

    /** Во внешнем файле отделяет секции вместе с их комментариями, во вложенной строке сохраняет прежние интервалы. */
    @Test
    void separatesOnlyTopLevelSections() {
        String target = """
                server:
                  host: localhost
                  port: 8080
                # База данных
                database:
                  pool: 4
                data:
                  config.yaml: |
                    server:
                      port: 80
                    database:
                      host: local
                """;
        String reference = target.replace("port: 80\n", "port: 80\n      tls: true\n");
        MigrationPlan plan = new MigrationPlan(reference, target, CHECK);
        String path = "$.data[\"config.yaml\"].server.tls";

        assertEquals(reference.replace("# База данных", "\n# База данных").replace("data:\n", "\ndata:\n"),
                plan.preview(Map.of(path, new Decision(REFERENCE)), false, CHECK).text());
    }

    /** Разделитель не добавляет перевод строки к литералу с сохраняемым окончанием. */
    @Test
    void keepsTrailingLiteralBreaksBetweenTopLevelSections() {
        String target = "data:\n  script: |+\n    echo ready\n\nport: 80\n";
        String reference = target + "mode: safe\n";
        MigrationPlan plan = new MigrationPlan(reference, target, CHECK);

        assertEquals(reference.replace("mode:", "\nmode:"),
                plan.preview(Map.of("$.mode", new Decision(REFERENCE)), false, CHECK).text());
    }

    /** Иное значение, YAML-тип или вид узла по существующему пути сохраняют исходный текст цели целиком. */
    @Test
    void preservesValuesAndConflictingTypesVerbatim() {
        String target = "a: 16\nb:\nc: 1.2\nd: 'true' # local\ne: {q: 1}\nf: text\n";
        MigrationPlan plan = new MigrationPlan("a: 0x10\nb: ~\nc: 1.20\nd: true\ne: [1]\nf: {new: 1}", target, CHECK);

        assertTrue(plan.changes().isEmpty());

        for (boolean reorder : List.of(true, false)) {
            assertEquals(target, plan.preview(Map.of("$.f", new Decision(REFERENCE)), reorder, CHECK).text());
        }
    }

    /** Заглушка заменяет новую ветку или элемент целиком и не требует повторного решения при следующем переносе. */
    @Test
    void placeholderAddsOneStringAtEachMissingPath() {
        String reference = "features: {cache: true}\nports: [80, 443]\noptional: null\n";
        MigrationPlan plan = new MigrationPlan(reference, "ports: [80]", CHECK);
        Decision stub = new Decision(PLACEHOLDER);
        Map<String, Decision> decisions = Map.of("$.features", stub, "$.ports[+1]", stub, "$.optional", stub);
        Preview preview = plan.preview(decisions, true, CHECK);

        assertEquals(0, preview.unresolved());
        assertYaml("features: 'TODO MOCK'\nports: [80, 'TODO MOCK']\noptional: 'TODO MOCK'", preview.text());
        MigrationPlan repeated = new MigrationPlan(reference, preview.text(), CHECK);

        assertTrue(repeated.changes().isEmpty());
        assertEquals(preview.text(), repeated.preview(Map.of(), true, CHECK).text());
    }

    /** Заглушка заменяет объект между совпавшими соседями и сохраняет строковый тип при обоих режимах порядка. */
    @Test
    void matchesListPlaceholderAfterSaving() {
        String reference = "items: [{name: first}, {name: new}, {name: last}]";
        String target = "items: [{name: first}, {name: last}]";

        for (String marker : List.of("false", "TODO MOCK")) {
            MigrationPlan plan = new MigrationPlan(reference, target, marker, CHECK);
            assertEquals(List.of("$.items[+1]"), plan.changes().stream().map(Change::path).toList());

            for (boolean reorder : List.of(true, false)) {
                Preview result = plan.preview(Map.of("$.items[+1]", new Decision(PLACEHOLDER)), reorder, CHECK);
                String order = reorder ? "{name: first}, '%s', {name: last}" : "{name: first}, {name: last}, '%s'";
                assertYaml("items: [" + order.formatted(marker) + "]", result.text());
                assertEquals(0, result.unresolved());

                MigrationPlan repeated = new MigrationPlan(reference, result.text(), marker, CHECK);
                assertFalse(repeated.needsMigration(reorder));
                assertEquals(result.text(), repeated.preview(Map.of(), reorder, CHECK).text());
            }
        }
    }

    /** При создании файла по полям строковая заглушка не превращается в логическое значение. */
    @Test
    void preservesPlaceholderTypeInNewFile() {
        MigrationPlan copy = MigrationPlan.editableCopy("flag: true", "false", CHECK);
        assertYaml("flag: 'false'", copy.preview(Map.of("$.flag", new Decision(PLACEHOLDER)), true, CHECK).text());
    }

    /** Ручной ввод допускает произвольные вложения и явный null. Ошибка указывает путь новой ветки. */
    @Test
    void parsesManualYamlAndReportsItsPath() {
        MigrationPlan plan = new MigrationPlan("a: 2\nx: 9\ny: 'null'", "a: 1 # target", CHECK);
        Map<String, Decision> decisions = Map.of("$.x", new Decision(CUSTOM, "{v: [[false, '1']]}"), "$.y", new Decision(CUSTOM, "null"));
        String result = plan.preview(decisions, true, CHECK).text();
        assertYaml("a: 1\nx: {v: [[false, '1']]}\ny: null", result);
        assertTrue(result.contains("a: 1 # target"));

        for (String invalid : List.of("", "# empty", "[", "<<: [a]", "---\na\n---\nb")) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> plan.preview(Map.of("$.x", new Decision(CUSTOM, invalid)), true, CHECK));
            assertTrue(error.getMessage().contains("$.x"), error.getMessage());
        }
    }

    /** Внутри списка сохраняет связанный по позиции скаляр. Удаляет несопоставленный элемент по решению. */
    @Test
    void resolvesNestedSequenceItemsAndRetainsTargetOrderOnRequest() {
        MigrationPlan nested = new MigrationPlan("p: [[x, b, c]]", "p: [[a, b]]", CHECK);

        assertEquals(List.of("$.p[0][+2]"), nested.changes().stream().map(Change::path).toList());
        assertYaml("p: [[a, b, c]]", nested.preview(Map.of("$.p[0][+2]", new Decision(REFERENCE)), true, CHECK).text());

        MigrationPlan ordered = new MigrationPlan("p: [two, one, new]", "p: [one, local, two]", CHECK);
        Map<String, Decision> values = Map.of("$.p[+2]", new Decision(REFERENCE), "$.p[1]", new Decision(DELETE));
        assertYaml("p: [two, one, new]", ordered.preview(values, true, CHECK).text());
        assertYaml("p: [one, two, new]", ordered.preview(values, false, CHECK).text());
    }

    /** У именованных объектов переносит только новые поля, включая поле со значением null. */
    @Test
    void alignsObjectsBeforeComparingTheirFields() {
        MigrationPlan plan = new MigrationPlan("[{name: api, port: 8080, tls: null}, {name: db}]",
                "[{name: db}, {name: api, port: 80, legacy: false}]", CHECK);
        assertEquals(List.of("$[1].tls"), plan.changes().stream().map(Change::path).toList());
        assertYaml("[{name: api, port: 80, tls: null}, {name: db}]",
                plan.preview(Map.of("$[1].tls", new Decision(REFERENCE)), true, CHECK).text());
    }

    /** Пустой документ, YAML-null и строковое значение «null» обрабатываются раздельно и на уровне корня. */
    @Test
    void distinguishesEmptyDocumentAndExplicitNull() {
        MigrationPlan add = new MigrationPlan("null", "# header", CHECK);

        assertEquals(List.of("$"), add.changes().stream().map(Change::path).toList());
        assertEquals("# header\nnull", add.preview(Map.of("$", new Decision(REFERENCE)), false, CHECK).text());
        MigrationPlan remove = new MigrationPlan("# empty", "# header\n--- null\n... # end\n", CHECK);

        assertTrue(remove.changes().isEmpty());
        String deleted = remove.preview(Map.of(), true, CHECK).text();
        assertYaml("", deleted);
        assertTrue(deleted.contains("# header"));
        assertTrue(deleted.contains("# end"));
        MigrationPlan types = new MigrationPlan("null", "'null'", CHECK);

        assertTrue(types.changes().isEmpty());
        assertEquals("'null'", types.preview(Map.of(), true, CHECK).text());
    }

    /** Предлагаемый фрагмент можно самостоятельно разобрать, включая маркеры документа, литералы и null. */
    @Test
    void displayedValuesAreStandaloneYaml() {
        for (String field : List.of("a: ...", "a: --- abc", "a: |+\n  text\n\n", "a:")) {
            MigrationPlan plan = new MigrationPlan(field, "{}", CHECK);
            String fragment = plan.changes().getFirst().reference();
            Preview copied = plan.preview(Map.of("$.a", new Decision(REFERENCE)), true, CHECK);
            assertYaml(copied.text(), plan.preview(Map.of("$.a", new Decision(CUSTOM, fragment)), true, CHECK).text());
        }
        MigrationPlan root = new MigrationPlan("---", "", CHECK);
        assertYaml("null", root.preview(Map.of("$", new Decision(REFERENCE)), false, CHECK).text());
    }

    /** Кавычки в пути сохраняют различие между ключом с точкой, вложенным полем и буквальным индексом. */
    @Test
    void escapesMapPaths() {
        MigrationPlan plan = new MigrationPlan("'a.b': 2\n'q[0]': 3\na: {b: 4}", "a: {}", CHECK);

        assertEquals(List.of("$[\"a.b\"]", "$[\"q[0]\"]", "$.a.b"), plan.changes().stream().map(Change::path).toList());
    }
}
