package dev.configpassage.core.migration;

import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.ChangeDiff;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.migration.MigrationPlan.Preview;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** «Не добавлять» завершает выбор, но не создаёт ни поля, ни пустой оболочки новой ветки. */
class SkipAdditionTest {
    private static final Runnable CHECK = () -> {};
    private static final Decision SKIP = new Decision(Choice.SKIP);

    /** Решение можно заменить или сбросить. Удаление устаревших полей остаётся автоматическим. */
    @Test
    void skipsOnlyTheSelectedAddition() {
        MigrationPlan plan = new MigrationPlan("host: dev\nextra: true\n", "host: test\nold: 1\n", CHECK);
        Preview skipped = plan.preview(Map.of("$.extra", SKIP), true, CHECK);
        assertEquals("host: test\n", skipped.text());
        assertFalse(skipped.skipped());
        assertEquals(0, skipped.unresolved());
        assertTrue(skipped.selectedFragments().isEmpty());
        assertEquals(1, plan.preview(Map.of(), true, CHECK).unresolved());
        assertTrue(plan.preview(Map.of("$.extra", new Decision(Choice.REFERENCE)), true, CHECK).text().contains("extra: true"));
    }

    /** Пропущенный элемент не меняет группу ни в итоговом тексте, ни в локальном сравнении. */
    @Test
    void skipsNestedListItem() {
        String target = "pipeline: [[reserve]]\n";
        MigrationPlan plan = new MigrationPlan("pipeline: [[reserve, authorize]]\n", target, CHECK);
        String path = plan.changes().getFirst().path();
        ChangeDiff diff = plan.previewChange(path, SKIP, true, CHECK);
        assertEquals(diff.before(), diff.after());
        assertEquals(target, plan.preview(Map.of(path, SKIP), false, CHECK).text());
    }

    /** В обоих режимах создания файла пропуск всех полей исключает также родительские блоки и литералы. */
    @Test
    void omitsMissingFileWhenAllKeysAreSkipped() {
        String source = "# header\nconfig: |\n  server:\n    port: 80\n  host: dev\n";
        for (AdditionMode mode : List.of(AdditionMode.KEYS, AdditionMode.COPY)) {
            MigrationPlan plan = new MigrationPlan(source, null, Choice.PLACEHOLDER_TEXT, mode, CHECK);
            Preview partial = plan.preview(Map.of("$.config.server.port", SKIP, "$.config.host", new Decision(Choice.REFERENCE)), true, CHECK);
            assertEquals("# header\nconfig: |\n  host: dev\n", partial.text());
            assertFalse(partial.skipped());
            Preview all = plan.preview(Map.of("$.config.server.port", SKIP, "$.config.host", SKIP), true, CHECK);
            assertTrue(all.skipped());
            assertEquals("", all.text());
            assertEquals(0, all.unresolved());
        }
    }

    /** Пропущенный новый файл отличается от пустого эталона и от существующего файла с комментарием. */
    @Test
    void distinguishesSkippedAndEmptyFiles() {
        Map<String, Decision> skipRoot = Map.of("$", SKIP);
        assertTrue(new MigrationPlan("flag: true", "", CHECK).preview(skipRoot, true, CHECK).skipped());
        assertFalse(new MigrationPlan("", "", CHECK).preview(Map.of(), true, CHECK).skipped());
        MigrationPlan existing = new MigrationPlan("flag: true", "# local\n", CHECK);
        assertEquals("# local\n", existing.preview(skipRoot, true, CHECK).text());
    }

    /** Для пустого объекта JS пропуск в редактируемой копии убирает и обёртку скрипта. */
    @Test
    void skipsEmptyScriptInEditableCopy() {
        MigrationPlan plan = MigrationPlan.editableCopy("script: |\n  window.config = {};\n", CHECK);
        assertTrue(plan.previewChange("$.script", SKIP, true, CHECK).after().isEmpty());
        assertTrue(plan.preview(Map.of("$.script", SKIP), true, CHECK).skipped());
    }
}
