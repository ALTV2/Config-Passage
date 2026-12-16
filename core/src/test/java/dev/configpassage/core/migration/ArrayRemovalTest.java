package dev.configpassage.core.migration;

import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.enums.ArrayRemoval;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.migration.MigrationPlan.Preview;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static dev.configpassage.core.enums.ArrayRemoval.*;
import static dev.configpassage.core.migration.MigrationFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет общие правила удаления для очереди файлов, таблицы и вложенных документов. */
class ArrayRemovalTest {
    /** Строит план отдельного файла с явным правилом проекта. */
    private static MigrationPlan plan(String reference, String target, ArrayRemoval removal) {
        return new MigrationPlan(reference, target, "TODO", AdditionMode.BLOCKS, removal, CHECK);
    }

    /** Пустой массив в эталоне отличается от удалённого ключа. Решение касается целой ветки элемента. */
    @Test
    void handlesEveryTypeOfExtraItemWithAndWithoutReordering() {
        String target = "[null, old, {id: local, ports: [1, 2]}, [x, y], old]";
        for (boolean reorder : List.of(false, true)) {
            MigrationPlan confirm = plan("[]", target, CONFIRM);
            assertEquals(5, confirm.changes().size());
            assertTrue(confirm.changes().stream().allMatch(Change::removal));
            assertFalse(confirm.hasAutomaticChanges(reorder));
            assertEquals(new Preview(target, 5), confirm.preview(Map.of(), reorder, CHECK));

            MigrationPlan keep = plan("[]", target, KEEP);
            assertFalse(keep.needsMigration(reorder));
            assertEquals(new Preview(target, 0), keep.preview(Map.of(), reorder, CHECK));

            MigrationPlan auto = plan("[]", target, AUTO);
            assertTrue(auto.hasAutomaticChanges(reorder));
            assertTrue(auto.changes().isEmpty());
            assertEquals(new Preview("[]", 0), auto.preview(Map.of(), reorder, CHECK));
        }
    }

    /** Удалённый ключ со всем списком и обычные поля сопоставленных объектов всегда исчезают целиком. */
    @Test
    void removesMissingKeysUnderAllPolicies() {
        String source = "clients: [{id: api, port: 80}]\n";
        String target = "clients: [{id: api, port: 81, old: [a, b]}]\nobsolete: [[1], [2]]\n";
        for (ArrayRemoval removal : ArrayRemoval.values()) {
            MigrationPlan plan = plan(source, target, removal);
            assertTrue(plan.changes().isEmpty());
            assertTrue(plan.hasAutomaticChanges(false));
            assertEquals("clients: [{id: api, port: 81}]\n", plan.preview(Map.of(), true, CHECK).text());
        }
    }

    /** Новые элементы требуют решения и при автоматическом удалении, и при сохранении лишних. */
    @Test
    void keepsAdditionsManualAndRespectsReordering() {
        String reference = "roles: [a, b, new]\n";
        String target = "roles: [b, local, a]\n";
        for (ArrayRemoval removal : List.of(AUTO, KEEP)) {
            MigrationPlan plan = plan(reference, target, removal);
            assertEquals(List.of("$.roles[+2]"), plan.changes().stream().map(Change::path).toList());
            assertEquals(1, plan.preview(Map.of(), false, CHECK).unresolved());
            Map<String, Decision> selected = Map.of("$.roles[+2]", TAKE_REFERENCE);
            String ordered = plan.preview(selected, true, CHECK).text();
            String original = plan.preview(selected, false, CHECK).text();
            assertEquals(removal == AUTO ? "roles: [a, b, new]\n" : "roles: [a, local, b, new]\n", ordered);
            assertEquals(removal == AUTO ? "roles: [b, a, new]\n" : "roles: [b, local, a, new]\n", original);
            assertFalse(plan(reference, ordered, removal).needsMigration(true));
            assertFalse(plan(reference, original, removal).needsMigration(false));
        }
    }

    /** Повторная миграция после добавления дубликата не должна удалять порт целевого контура. */
    @Test
    void repeatedMigrationKeepsLocalPortBeforeDuplicate() {
        for (String reference : List.of("ports: [80, 80]", "ports: [[80, 80], [443]]")) {
            for (ArrayRemoval removal : ArrayRemoval.values()) {
                MigrationPlan first = plan(reference, reference.replace("80, 80", "8080"), removal);
                assertEquals(1, first.changes().size());
                String path = first.changes().getFirst().path();
                String migrated = first.preview(Map.of(path, TAKE_REFERENCE), true, CHECK).text();
                assertEquals(reference.replace("80, 80", "8080, 80"), migrated);
                MigrationPlan next = plan(reference, migrated, removal);
                assertFalse(next.needsMigration(true), migrated);
                assertEquals(migrated, next.preview(Map.of(), true, CHECK).text());
            }
        }
    }

    /** При частичной записи скрытое решение из старого черновика не может изменить правило проекта. */
    @Test
    void respectsPolicyDuringPartialMigration() {
        String reference = "ports: [80]\nnew: {one: 1, two: 2}\n";
        String target = "ports: [80, 81]\n";
        for (ArrayRemoval mode : List.of(AUTO, KEEP)) {
            MigrationPlan plan = new MigrationPlan(reference, target, "TODO", AdditionMode.KEYS, mode, CHECK);
            Decision stale = new Decision(mode == AUTO ? Choice.KEEP : Choice.DELETE);
            Preview result = plan.preview(Map.of("$.ports[1]", stale, "$.new.one", TAKE_REFERENCE), true, CHECK);
            assertEquals(1, result.unresolved());
            assertEquals(mode == KEEP, result.text().contains("81"));

            MigrationPlan next = plan(reference, result.text(), mode);
            assertEquals(List.of("$.new.two"), next.changes().stream().map(Change::path).toList());
        }
    }

    /** Раскрытие одинакового литерала для соседнего контура не должно возвращать ручные удаления в таблицу. */
    @Test
    void preservesPolicyWhenRebuildingTheTableIndex() {
        String source = "config: |\n  key: dev\nsteps: [[reserve]]\n";
        String target = source.replace("[reserve]", "[reserve, local]");
        for (ArrayRemoval mode : List.of(AUTO, KEEP)) {
            MigrationPlan table = plan(source, target, mode).forTable(Set.of("$.config.key"), CHECK);
            assertNotNull(table.existing("$.config.key"));
            assertTrue(table.changes().isEmpty());
            assertEquals(mode == AUTO, table.hasAutomaticChanges(false));
            assertEquals(mode == AUTO ? source : target, table.preview(Map.of(), true, CHECK).text());
        }
    }

    /** Вложенные YAML и JavaScript наследуют настройку внешнего файла. Повторный проход не требует записи. */
    @Test
    void appliesToEmbeddedLists() {
        for (String body : List.of("ports: [80, 81]", "const config = {ports: [80, 81]};\nwindow.config = config;")) {
            String target = "config: |\n" + body.indent(2);
            String source = target.replace("[80, 81]", "[80]");
            MigrationPlan keep = plan(source, target, KEEP);
            assertFalse(keep.needsMigration(true));
            assertEquals(target, keep.preview(Map.of(), true, CHECK).text());
            MigrationPlan auto = plan(source, target, AUTO);
            assertTrue(auto.hasAutomaticChanges(false));
            Preview preview = auto.preview(Map.of(), false, CHECK);
            assertEquals(0, preview.unresolved());
            assertFalse(preview.text().contains("81"));
            assertFalse(plan(source, preview.text(), CONFIRM).needsMigration(true));
        }
    }
}
