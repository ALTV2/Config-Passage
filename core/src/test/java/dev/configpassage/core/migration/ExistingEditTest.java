package dev.configpassage.core.migration;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Проверяет явные замены видимых ячеек независимо от обязательных добавлений. */
class ExistingEditTest {
    private static final Runnable CHECK = () -> {};

    /** Формирует решение пользователя без изменения остальных значений цели. */
    private static Decision custom(String yaml) {
        return new Decision(Choice.CUSTOM, yaml);
    }

    /** Обычное сравнение не показывает существующие значения и не может заменить их случайным решением. */
    @Test
    void requiresAnExplicitVisibleFieldAndManualInput() {
        String text = "port: 91\nprivate: 12\n";
        MigrationPlan plain = new MigrationPlan("port: 80\nprivate: 11", text, CHECK);
        MigrationPlan table = plain.forTable(Set.of("$.port"), CHECK);
        assertTrue(table.changes().isEmpty());
        assertFalse(table.needsMigration(true));
        assertNull(table.existing("$.private"));
        assertEquals(text, table.preview(Map.of("$.port", custom("99")), true, CHECK).text());
        assertThrows(IllegalArgumentException.class,
                () -> table.preview(Map.of(), Map.of("$.private", custom("42")), true, CHECK));
        assertThrows(IllegalArgumentException.class,
                () -> plain.preview(Map.of(), Map.of("$.port", custom("99")), true, CHECK));
        assertThrows(IllegalArgumentException.class,
                () -> table.preview(Map.of(), Map.of("$.port", new Decision(Choice.REFERENCE)), true, CHECK));
        assertEquals("port: 99\n\nprivate: 12\n",
                table.preview(Map.of(), Map.of("$.port", custom("99")), true, CHECK).text());
        assertEquals(text, table.preview(Map.of(), true, CHECK).text());
    }

    /** Сопоставление по идентификатору защищает соседний объект при перестановке массива. */
    @Test
    void editsMatchedObjectAndKeepsMissingValuesPending() {
        String reference = "rows: [{id: api, port: 80}, {id: cache, port: 81}]\nnew: 1";
        String target = "rows: [{id: cache, port: 201}, {id: api, port: '202'}]";
        String path = "$.rows[0].port";
        MigrationPlan plan = new MigrationPlan(reference, target, CHECK).forTable(Set.of(path), CHECK);
        assertEquals("'202'", plan.existing(path).editor(CHECK).valueText());
        assertTrue(plan.existing(path).diff(custom("300"), CHECK).after().contains("port: 300"));
        for (boolean reorder : new boolean[]{true, false}) {
            MigrationPlan.Preview edited = plan.preview(Map.of(), Map.of(path, custom("300")), reorder, CHECK);
            assertEquals(1, edited.unresolved());
            assertTrue(edited.text().contains("id: api, port: 300"), edited.text());
            assertTrue(edited.text().contains("id: cache, port: 201"), edited.text());
        }
    }

    /** Идентичный вложенный скрипт может отображаться в строке, созданной другим контуром. */
    @Test
    void editsIdenticalNestedScriptInsideYaml() {
        String yaml = "data: |\n  app.js: |\n    const config = {port: 80};\n    window.config = config\n";
        String path = "$.data[\"app.js\"].port";
        MigrationPlan table = new MigrationPlan(yaml, yaml, CHECK).forTable(Set.of(path), CHECK);
        assertEquals("80", table.existing(path).summary());
        assertEquals(yaml, table.preview(Map.of(), true, CHECK).text());
        String updated = table.preview(Map.of(), Map.of(path, custom("9001")), true, CHECK).text();
        assertTrue(updated.contains("9001") && updated.contains("window.config = config"), updated);
        assertTrue(table.existing(path).diff(custom("9001"), CHECK).before().contains("80"));
    }

    /** Сброс замены всей ветки снова требует выбора по внутреннему добавлению. */
    @Test
    void parentOverrideSupersedesOnlyItsOwnChildren() {
        MigrationPlan table = new MigrationPlan("app: {a: 1, b: 2}\napp2: {c: 3}", "app: {a: 9}\napp2: {}", CHECK)
                .forTable(Set.of("$.app"), CHECK);
        MigrationPlan.Preview replaced = table.preview(Map.of(), Map.of("$.app", custom("{a: 7}")), false, CHECK);
        assertEquals(1, replaced.unresolved());
        assertTrue(replaced.text().contains("a: 7"));
        assertEquals(2, table.preview(Map.of(), false, CHECK).unresolved());
    }

    /** Для редактора берётся полный текст цели с исходным типом, даже когда ячейка показывает сокращение. */
    @Test
    void opensUnabridgedScalarsAndKeepsLocalComments() {
        String longValue = "a".repeat(1500);
        String target = "description: " + longValue + " # note\ntext: |\n  value\n";
        MigrationPlan table = new MigrationPlan(target, target, CHECK).forTable(Set.of("$.description", "$.text"), CHECK);
        ExistingValue description = table.existing("$.description");
        assertTrue(description.summary().endsWith("…"));
        assertTrue(description.editor(CHECK).valueText().contains(longValue));
        assertEquals("value\n", table.existing("$.text").editor(CHECK).valueText());
        String result = table.preview(Map.of(), Map.of("$.description", custom("null"),
                "$.text", Decision.text("hello\nworld\n")), true, CHECK).text();
        assertTrue(result.contains("null # note") && result.contains("hello\n  world"), result);
    }
}
