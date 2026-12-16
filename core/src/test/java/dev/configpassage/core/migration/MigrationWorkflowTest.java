package dev.configpassage.core.migration;

import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.enums.ArrayRemoval;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.yaml.YamlLayout;
import java.util.*;
import org.junit.jupiter.api.Test;

import static dev.configpassage.core.migration.MigrationFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет отбор файлов, общий путь эталона и значения, которые увидит пользователь перед записью. */
class MigrationWorkflowTest {
    private static final String COPY_SOURCE = """
                # settings
                env: dev
                clients: [{name: billing, port: 80}]
                empty: {}
                config: |
                  nested: |
                    a: 1
                    b: 2
                """;

    /** Отдельные решения и локальные значения контуров не должны изменять общее дерево эталона. */
    @Test
    void sharesOnlyTheReferenceAcrossTargets() {
        String yaml = "port: 80\ndebug: true\n";
        YamlLayout reference = new YamlLayout("dev", yaml, CHECK);
        MigrationPlan test = new MigrationPlan(reference, "port: 81\n", "X", AdditionMode.KEYS, ArrayRemoval.CONFIRM, CHECK);
        MigrationPlan prod = new MigrationPlan(reference, "port: 82\n", "Y", AdditionMode.KEYS, ArrayRemoval.KEEP, CHECK);

        assertEquals("port: 81\ndebug: X\n", test.preview(Map.of("$.debug", USE_PLACEHOLDER), true, CHECK).text());
        assertEquals("port: 82\ndebug: true\n", prod.preview(Map.of("$.debug", TAKE_REFERENCE), true, CHECK).text());
        assertEquals(1, test.preview(Map.of(), true, CHECK).unresolved());
        assertEquals(yaml, reference.replaceRoot(reference.root(), CHECK));
    }

    /** Перестановка попадает в очередь только при включённом порядке, удаление — в любом режиме. */
    @Test
    void filtersOnStructuralChangesOnly() {
        MigrationPlan values = new MigrationPlan("port: 80\ncfg: |\n  host: dev\n", "# test\nport: 81\ncfg: |-\n  host: test\n", CHECK);

        assertFalse(values.needsMigration(true));
        MigrationPlan order = new MigrationPlan("a: 1\nb: 2", "b: 99\na: null", CHECK);

        assertFalse(order.needsMigration(false));
        assertTrue(order.needsMigration(true));
        assertTrue(new MigrationPlan("a: 1", "a: 2\nb: null", CHECK).needsMigration(false));
        assertTrue(new MigrationPlan("", "null", CHECK).needsMigration(false));
        assertTrue(new MigrationPlan("items: [x, x]", "items: [x]", CHECK).needsMigration(false));
        assertTrue(new MigrationPlan("cfg: |\n  a: 1\n", "cfg: |\n  a: 2\n  old: 3\n", CHECK).needsMigration(false));
        assertFalse(new MigrationPlan("a: [1]", "a: disabled", CHECK).needsMigration(true));
    }

    /** У одного дополнения разные целевые индексы и один общий путь в эталоне. */
    @Test
    void matchesTheSourceElementAcrossReorderedTargets() {
        String ref = "clients: [{name: billing, retries: [1, 2]}, {name: stock, retries: [1, 2]}]";
        MigrationPlan left = new MigrationPlan(ref, "clients: [{name: stock, retries: [1]}, {name: billing, retries: [1]}]", CHECK);
        MigrationPlan right = new MigrationPlan(ref, "clients: [{name: billing, retries: [1]}, {name: stock, retries: [1]}]", CHECK);
        MigrationPlan.Change billing = left.changes().getFirst();

        assertEquals("$.clients[1].retries[+1]", billing.path());
        assertEquals("$.clients[0].retries[1]", billing.referencePath());
        assertEquals(billing.referencePath(), right.changes().getFirst().referencePath());
        assertNotEquals(billing.referencePath(), right.changes().getLast().referencePath());
    }

    /** Пустые коллекции, списки и двойной литерал редактируются без повторного ввода соседних полей. */
    @Test
    void editsSelectedLeavesOfAnExactCopy() {
        MigrationPlan plan = MigrationPlan.editableCopy(COPY_SOURCE, CHECK);

        assertEquals(List.of("$.env", "$.clients[0].name", "$.clients[0].port", "$.empty", "$.config.nested.a", "$.config.nested.b"),
                plan.changes().stream().map(MigrationPlan.Change::path).toList());
        assertEquals(COPY_SOURCE, plan.preview(Map.of(), true, CHECK).text());
        Map<String, Decision> changes = Map.of("$.env", new Decision(Choice.CUSTOM, "prod"),
                "$.clients[0].port", new Decision(Choice.CUSTOM, "443"), "$.config.nested.a", USE_PLACEHOLDER);
        MigrationPlan.Preview preview = plan.preview(changes, true, CHECK);

        assertEquals(0, preview.unresolved());
        assertEquals("port: 443\n", preview.selectedFragments().get("$.clients[0].port").text());
        assertTrue(preview.text().contains("env: prod"));
        assertTrue(preview.text().contains("a: TODO MOCK"));
        assertTrue(preview.text().contains("b: 2"));
        assertTrue(preview.text().contains("billing"));
        assertEquals(COPY_SOURCE, plan.preview(Map.of(), false, CHECK).text());
    }

    /** Если заглушка заменяет литерал, diff показывает поле YAML, а при вводе текста — содержимое литерала. */
    @Test
    void rendersActualLiteralAndPlaceholderChoices() {
        MigrationPlan plan = new MigrationPlan("cmd: |-\n  echo hi\n", "{}", CHECK);
        MigrationPlan.Preview placeholder = plan.preview(Map.of("$.cmd", USE_PLACEHOLDER), true, CHECK);

        assertEquals(new MigrationPlan.Fragment("cmd: TODO MOCK\n", false), placeholder.selectedFragments().get("$.cmd"));
        MigrationPlan.Preview custom = plan.preview(Map.of("$.cmd", Decision.text("echo prod\n")), true, CHECK);

        assertEquals(new MigrationPlan.Fragment("echo prod\n", true), custom.selectedFragments().get("$.cmd"));
    }
}
