package dev.configpassage.core.migration;

import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.ChangeDiff;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.migration.MigrationPlan.Preview;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static dev.configpassage.core.enums.Choice.*;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет запись части решений и повторное сравнение без сохранённого состояния сессии. */
class PartialMigrationTest {
    private static final Runnable CHECK = () -> {};
    private static final Decision TAKE = new Decision(REFERENCE);
    private static final Decision REMOVE = new Decision(DELETE);

    /** Принимает часть полей, подтверждает одно удаление и возвращает нерешённые строки при повторном запуске. */
    @Test
    void repeatsOnlyOutstandingChangesAfterPartialWrite() {
        String reference = "clients: [http]\nconfig: {tls: true, port: 80}\n";
        String target = "clients: [old, http, local]\nremoved: [a, b]\n";
        MigrationPlan plan = new MigrationPlan(reference, target, "TODO", AdditionMode.KEYS, CHECK);
        Map<String, Decision> choices = Map.of("$.config.port", new Decision(CUSTOM, "90"), "$.clients[0]", REMOVE);
        Preview partial = plan.preview(choices, true, CHECK);
        assertEquals(2, partial.unresolved());
        assertTrue(partial.text().contains("[http, local]"));
        assertTrue(partial.text().contains("port: 90"));
        assertFalse(partial.text().contains("tls"));
        assertFalse(partial.text().contains("removed"));
        assertEquals(partial, plan.preview(choices, true, CHECK));

        MigrationPlan next = new MigrationPlan(reference, partial.text(), CHECK);
        assertEquals(List.of("$.clients[1]", "$.config.tls"), next.changes().stream().map(Change::path).toList());
        Preview done = next.preview(Map.of("$.clients[1]", REMOVE, "$.config.tls", TAKE), true, CHECK);
        assertEquals(0, done.unresolved());
        MigrationPlan again = new MigrationPlan(reference, done.text(), CHECK);
        assertFalse(again.needsMigration(true));
        assertEquals(done.text(), again.preview(Map.of(), true, CHECK).text());
    }

    /** Подтверждение относится к конкретному индексу, в том числе у объектов, списков и YAML null. */
    @Test
    void keepsEveryKindOfUnconfirmedItem() {
        String target = "[null, {id: local, hosts: [a, b]}, [x, y], plain]";
        MigrationPlan plan = new MigrationPlan("[]", target, CHECK);
        assertFalse(plan.hasAutomaticChanges(true));
        assertEquals(4, plan.preview(Map.of(), true, CHECK).unresolved());
        assertEquals(target, plan.preview(Map.of(), true, CHECK).text());
        assertTrue(plan.changes().get(1).displayPath().contains("id=\"local\""));
        assertEquals("null", plan.changes().getFirst().valueText());
        for (boolean reorder : List.of(true, false)) {
            Preview partial = plan.preview(Map.of("$[0]", REMOVE, "$[2]", REMOVE, "$[1]", new Decision(KEEP)), reorder, CHECK);
            assertEquals(1, partial.unresolved());
            assertEquals("[{id: local, hosts: [a, b]}, plain]", partial.text());
            assertEquals(2, new MigrationPlan("[]", partial.text(), CHECK).changes().size());
        }
        assertThrows(IllegalArgumentException.class, () -> plan.preview(Map.of("$[1]", TAKE), true, CHECK));
    }

    /** Ручной пропуск и сохранение элемента закрывают вопросы только до следующего сравнения. */
    @Test
    void keepsDecisionsInTheCurrentSessionOnly() {
        String ref = "p: [[reserve]]\nnew: true\n";
        String target = "p: [[reserve, obsolete]]\n";
        MigrationPlan plan = new MigrationPlan(ref, target, CHECK);
        String path = "$.p[0][1]";
        Map<String, Decision> choices = Map.of(path, new Decision(KEEP), "$.new", new Decision(SKIP));
        Preview selected = plan.preview(choices, true, CHECK);
        assertEquals(target, selected.text());
        assertEquals(0, selected.unresolved());
        assertEquals(2, new MigrationPlan(ref, selected.text(), CHECK).changes().size());
        ChangeDiff diff = plan.previewChange(path, null, true, CHECK);
        assertTrue(diff.before().contains("obsolete"));
        assertFalse(diff.after().contains("obsolete"));
        assertEquals(diff.before(), plan.previewChange(path, new Decision(KEEP), true, CHECK).after());
        assertEquals("p: [[reserve]]\n", plan.preview(Map.of(path, REMOVE), true, CHECK).text());
        assertThrows(IllegalArgumentException.class, () -> plan.preview(Map.of("$.new", REMOVE), true, CHECK));
    }

    /** Вложенный YAML и конфиг JavaScript проходят те же проверки, что и внешний список. */
    @Test
    void confirmsRemovalsInsideLiterals() {
        for (String body : List.of("hosts: [1, 2]", "const config = {hosts: [1, 2]};\nwindow.config = config;")) {
            String target = "config: |\n" + body.indent(2);
            String ref = target.replace("[1, 2]", "[1]");
            MigrationPlan plan = new MigrationPlan(ref, target, CHECK);
            assertEquals(List.of("$.config.hosts[1]"), plan.changes().stream().map(Change::path).toList());
            assertEquals(target, plan.preview(Map.of(), true, CHECK).text());
            String written = plan.preview(Map.of("$.config.hosts[1]", REMOVE), true, CHECK).text();
            assertFalse(new MigrationPlan(ref, written, CHECK).needsMigration(true), written);
        }
    }

    /** Пропуск нового файла и пропуск первой части его полей не создают пустые файлы. */
    @Test
    void defersMissingFileUntilItHasContent() {
        String source = "# config\napi: {host: dev, tls: true}\n";
        MigrationPlan keys = new MigrationPlan(source, null, "TODO", AdditionMode.KEYS, CHECK);
        assertTrue(keys.preview(Map.of(), true, CHECK).skipped());
        assertTrue(keys.preview(Map.of("$.api.tls", new Decision(SKIP)), true, CHECK).skipped());
        Preview part = keys.preview(Map.of("$.api.host", TAKE), true, CHECK);
        assertFalse(part.skipped());
        assertEquals(1, part.unresolved());
        assertEquals("# config\napi: {host: dev}\n", part.text());
        assertTrue(new MigrationPlan(source, "", CHECK).preview(Map.of(), true, CHECK).skipped());
    }
}
