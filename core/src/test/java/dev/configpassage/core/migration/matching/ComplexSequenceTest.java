package dev.configpassage.core.migration.matching;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan;
import dev.configpassage.core.yaml.YamlDocument;
import dev.configpassage.core.yaml.YamlKeys;
import dev.configpassage.core.yaml.YamlTree;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Проверяет соответствие сложных элементов между контурами и безопасное поведение при неоднозначности. */
class ComplexSequenceTest {
    private static final Runnable CHECK = () -> {};

    /** {@return индексы элементов цели в порядке эталона, в том числе −1 для несопоставленных} */
    private static int[] links(String source, String target) {
        List<YamlDocument.Node> referenceItems = YamlDocument.parse(source, CHECK).root.children();
        List<YamlDocument.Node> targetItems = YamlDocument.parse(target, CHECK).root.children();
        return SequenceAlignment.match(referenceItems, targetItems, new YamlKeys(), CHECK);
    }

    /** Вложенный id переживает переименование. Совпадающее имя при разных id не связывает объекты. */
    @Test
    void nestedIdentitySurvivesRenameAndRejectsConflictingId() {
        String reference = """
                - {metadata: {id: 2, name: renamed}, timeout: 1}
                - {metadata: {id: 3, name: stock}, timeout: 2}
                """;
        String target = """
                - {metadata: {id: 4, name: stock}, timeout: 300}
                - {metadata: {id: 2, name: billing}, timeout: 400}
                """;
        assertArrayEquals(new int[]{1, -1}, links(reference, target));
    }

    /** Скаляр между объектами не отключает проверку id соседей. */
    @Test
    void mixedSequenceKeepsTypedIds() {
        String reference = "[{id: '2', name: billing}, stop, {id: 1, value: dev}]";
        String target = "[{id: 1, value: test}, {id: 2, name: billing}, stop]";
        assertArrayEquals(new int[]{-1, 2, 0}, links(reference, target));
    }

    /** Все методы и пути по отдельности повторяются, а их пары различают маршруты. */
    @Test
    void matchesUniqueMethodAndPathTogether() {
        String reference = """
                - {method: GET,  path: /orders, timeout: 1}
                - {method: POST, path: /orders, timeout: 2}
                - {method: GET,  path: /stock,  timeout: 3}
                - {method: POST, path: /stock,  timeout: 4}
                """;
        String target = """
                - {method: POST, path: /orders, timeout: 12}
                - {method: POST, path: /stock,  timeout: 14}
                - {method: GET,  path: /stock,  timeout: 13}
                - {method: GET,  path: /orders, timeout: 11}
                """;
        assertArrayEquals(new int[]{3, 0, 2, 1}, links(reference, target));
    }

    /** Уникальное имя самого клиента важнее id вложенного ресурса, которым он пользуется. */
    @Test
    void clientOwnNameHasPriorityOverReferencedResource() {
        String reference = "[{name: a, db: {id: replica-1}}, {name: b, db: {id: replica-2}}]";
        String target = "[{name: b, db: {id: replica-1}}, {name: a, db: {id: replica-2}}]";
        assertArrayEquals(new int[]{1, 0}, links(reference, target));
        assertArrayEquals(new int[]{-1}, links("[{name: new, db: {id: shared}}]", "[{name: old, db: {id: shared}}]"));
    }

    /** Для анонимных объектов можно использовать сочетание полей, каждое из которых повторяется. */
    @Test
    void infersUniqueCompositeAcrossAnonymousObjects() {
        String reference = """
                - {system: a, shard: 1, timeout: 10}
                - {system: a, shard: 2, timeout: 20}
                - {system: b, shard: 1, timeout: 30}
                - {system: b, shard: 2, timeout: 40}
                """;
        String target = """
                - {shard: 2, system: b, timeout: 400}
                - {shard: 2, system: a, timeout: 200}
                - {shard: 1, system: a, timeout: 100}
                - {shard: 1, system: b, timeout: 300}
                """;
        assertArrayEquals(new int[]{2, 1, 3, 0}, links(reference, target));
        assertArrayEquals(new int[]{-1, -1},
                links("[{role: a, q: 1}, {role: b, q: 2}]", "[{role: a, q: 2}, {role: b, q: 1}]"));
    }

    /** При споре двух вложенных признаков одного приоритета соответствие остаётся неопределённым. */
    @Test
    void independentConflictingNestedNamesDoNotPickAnArbitraryWinner() {
        String reference = "[{x: {name: a}, y: {name: p}}, {x: {name: b}, y: {name: q}}]";
        String target = "[{x: {name: b}, y: {name: p}}, {x: {name: a}, y: {name: q}}]";
        assertArrayEquals(new int[]{-1, -1}, links(reference, target));
    }

    /** При перестановке вложенных списков кратность значений помогает отличить соседние элементы. */
    @Test
    void reordersBothLevelsAndPreservesMultiplicity() {
        String reference = "[[a, b, b], [a, a, b]]";
        String target = "[[b, a, a], [b, a, b]]";
        assertArrayEquals(new int[]{1, 0}, links(reference, target));
        MigrationPlan plan = new MigrationPlan(reference, target, CHECK);

        assertTrue(plan.changes().isEmpty());
        assertEquals(target, plan.preview(Map.of(), false, CHECK).text());
        String reordered = plan.preview(Map.of(), true, CHECK).text();

        assertTrue(YamlTree.same(YamlDocument.parse(reference, CHECK).root, YamlDocument.parse(reordered, CHECK).root));
    }

    /** Единственный анонимный объект с общим ключом сохраняет локальное значение и получает только новое поле. */
    @Test
    void pairsSingleAnonymousMapWithSharedFieldsBetweenAnchors() {
        String ref = "[first, {timeout: 30, tls: true}, last]";
        String target = "[first, {timeout: 60}, last]";
        assertArrayEquals(new int[]{0, 1, 2}, links(ref, target));
        assertArrayEquals(new int[]{-1}, links("[{tls: true}]", "[{timeout: 60}]"));
        MigrationPlan plan = new MigrationPlan(ref, target, CHECK);

        assertEquals(List.of("$[1].tls"), plan.changes().stream().map(MigrationPlan.Change::path).toList());
        MigrationPlan.Preview result = plan.preview(Map.of("$[1].tls", new MigrationPlan.Decision(Choice.REFERENCE)), true, CHECK);

        assertTrue(YamlTree.same(YamlDocument.parse("[first, {timeout: 60, tls: true}, last]", CHECK).root,
                YamlDocument.parse(result.text(), CHECK).root), result.text());
    }

    /** При неоднозначности новые объекты требуют отдельных решений, а несопоставленные целевые записи удаляются. */
    @Test
    void ambiguousObjectsStaySeparateAsNewAdditions() {
        String reference = "[{role: worker, payload: dev-a}, {role: worker, payload: dev-b}]";
        String target = "[{role: worker, payload: test-b}, {role: worker, payload: test-a}]";
        MigrationPlan plan = new MigrationPlan(reference, target, CHECK);

        assertEquals(List.of("$[+0]", "$[+1]"),
                plan.changes().stream().map(change -> change.path()).toList());
        MigrationPlan.Preview preview = plan.preview(Map.of(), true, CHECK);

        assertEquals(2, preview.unresolved());
        assertTrue(YamlDocument.parse(preview.text(), CHECK).root.children().isEmpty());
    }
}
