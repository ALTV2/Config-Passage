package dev.configpassage.core.migration;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;

import static dev.configpassage.core.migration.MigrationFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет значения для соседних контуров таблицы и независимую строку изменений структуры. */
class TableValuesTest {
    /** Контур с отсутствующей веткой и контур без одного вложенного поля используют одну систему координат. */
    @Test
    void ordersChangesAcrossDifferentTargetsByTheReference() {
        String source = "z: {list: [first, second]}\na: 2";
        MigrationPlan branch = new MigrationPlan(source, "a: 1", CHECK);
        MigrationPlan leaf = new MigrationPlan(source, "z: {list: [first]}", CHECK);
        assertArrayEquals(new int[]{0}, branch.referencePosition(branch.changes().getFirst()));
        assertArrayEquals(new int[]{0, 0, 1}, leaf.referencePosition(leaf.changes().getFirst()));
        assertArrayEquals(new int[]{1}, leaf.referencePosition(leaf.changes().getLast()));
        MigrationPlan copy = new MigrationPlan(source, "", CHECK);
        assertArrayEquals(new int[0], copy.referencePosition(copy.changes().getFirst()));
    }

    /** Сопоставленные элементы ищутся по позиции эталона, а значения берутся из цели с сохранением типа. */
    @Test
    void readsLocalScalarsUsingReferenceIndices() {
        String source = "clients: [{name: api, port: 80, enabled: true}, {name: auth, port: 90}]\nnew: {field: 2}";
        String target = "clients: [{name: auth, port: 9000}, {name: api, port: '8081', enabled: null}]";
        MigrationPlan plan = new MigrationPlan(source, target, CHECK);
        Set<String> paths = Set.of("$.clients[0].port", "$.clients[0].enabled", "$.clients[1].port", "$.new", "$.new.field");

        assertEquals(Map.of("$.clients[0].port", "'8081'", "$.clients[0].enabled", "null", "$.clients[1].port", "9000"),
                plan.existingValues(paths, CHECK));
        assertEquals(Map.of(), plan.existingValues(Set.of("$.clients[2]", "$.clients[0].unknown"), CHECK));
    }

    /** Совпадающие вложенные документы в плане могут не раскрываться, но их значения доступны для таблицы. */
    @Test
    void readsEmbeddedDataWhetherOrNotLiteralTextDiffers() {
        String source = """
                data:
                  app.yaml: |
                    runtime.js: |
                      const config = {api: {port: 8080, flags: [true, false]}};
                      window.config = config
                    retries: 5
                """;
        String port = "$.data[\"app.yaml\"][\"runtime.js\"].api.port";
        String flag = "$.data[\"app.yaml\"][\"runtime.js\"].api.flags[1]";
        Set<String> paths = Set.of(port, flag, "$.data[\"app.yaml\"].retries");

        for (String localPort : Set.of("8080", "9001")) {
            String target = source.replace("8080", localPort);
            MigrationPlan plan = new MigrationPlan(source, target, CHECK);
            assertEquals(Map.of(port, localPort, flag, "false", "$.data[\"app.yaml\"].retries", "5"),
                    plan.existingValues(paths, CHECK));
            assertFalse(plan.needsMigration(true));
            assertEquals(target, plan.preview(Map.of(), true, CHECK).text());
        }
    }

    /** Огромная ветка представлена числом элементов, короткие значения видны полностью, комментарии не попадают в ячейку. */
    @Test
    void limitsCollectionsAndLongStrings() {
        String text = "list: [one, two]\nbig: [1, 2, 3, 4, 5]\nsettings: {port: 9000}\n"
                + "description: 'false' # local\nsecret: " + "x".repeat(10_000);
        MigrationPlan plan = new MigrationPlan(text, text, CHECK);
        Map<String, String> cells = plan.existingValues(Set.of("$", "$.list", "$.big", "$.settings", "$.description", "$.secret"), CHECK);

        assertEquals("[one, two]", cells.get("$.list"));
        assertEquals("{port: 9000}", cells.get("$.settings"));
        assertEquals("[…] · элементов: 5", cells.get("$.big"));
        assertEquals("{…} · полей: 5", cells.get("$"));
        assertEquals("'false'", cells.get("$.description"));
        assertTrue(cells.get("$.secret").length() < 120 && cells.get("$.secret").endsWith("…"));
        assertThrows(CancellationException.class, () -> plan.existingValues(Set.of("$.big"), () -> {
            throw new CancellationException();
        }));
    }

    /** Вставка в начало и в середину не считается автоматической перестановкой уже существующих элементов. */
    @Test
    void excludesInsertionsEvenWhenTheyShiftExistingPositions() {
        String source = "new: true\nports: [80, 81, 82]\nextra: 1\nname: dev";
        MigrationPlan plan = new MigrationPlan(source, "ports: [80, 82]\nname: prod", CHECK);
        assertTrue(plan.needsMigration(false));
        assertFalse(plan.hasAutomaticChanges(false));
        assertFalse(plan.hasAutomaticChanges(true));
        assertFalse(new MigrationPlan(source, "", CHECK).hasAutomaticChanges(true));
        assertTrue(new MigrationPlan("", source, CHECK).hasAutomaticChanges(false));
    }

    /** В одном файле добавления могут сопровождаться как удалениями, так и перестановками. */
    @Test
    void detectsSimultaneousChangesRegardlessOfEqualSizes() {
        String source = "config: |\n  a: 1\n  new: 2\n  b: 3\n";
        MigrationPlan removed = new MigrationPlan(source, "config: |\n  a: 9\n  old: 1\n  b: 4\n", CHECK);
        assertTrue(removed.hasAutomaticChanges(false));
        assertTrue(removed.hasAutomaticChanges(true));
        assertEquals(1, removed.changes().size());

        MigrationPlan reordered = new MigrationPlan(source, "config: |\n  b: 4\n  a: 9\n", CHECK);
        assertTrue(reordered.hasAutomaticChanges(true));
        assertFalse(reordered.hasAutomaticChanges(false));
        assertTrue(reordered.needsMigration(false));
    }
}
