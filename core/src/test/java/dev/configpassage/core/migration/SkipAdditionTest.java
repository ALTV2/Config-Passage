package dev.configpassage.core.migration;

import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.ChangeDiff;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.migration.MigrationPlan.Preview;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static dev.configpassage.core.migration.MigrationFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/** «Не добавлять» завершает выбор, но не создаёт ни поля, ни пустой оболочки новой ветки. */
class SkipAdditionTest {
    /** Решение можно заменить или сбросить. Удаление устаревших полей остаётся автоматическим. */
    @Test
    void skipsOnlyTheSelectedAddition() {
        MigrationPlan plan = new MigrationPlan("host: dev\nextra: true\n", "host: test\nold: 1\n", CHECK);
        Preview skipped = plan.preview(Map.of("$.extra", SKIP_ADDITION), true, CHECK);
        assertEquals("host: test\n", skipped.text());
        assertFalse(skipped.skipped());
        assertEquals(0, skipped.unresolved());
        assertTrue(skipped.selectedFragments().isEmpty());
        assertEquals(1, plan.preview(Map.of(), true, CHECK).unresolved());
        assertTrue(plan.preview(Map.of("$.extra", TAKE_REFERENCE), true, CHECK).text().contains("extra: true"));
    }

    /** Пропущенный элемент не меняет группу ни в итоговом тексте, ни в локальном сравнении. */
    @Test
    void skipsNestedListItem() {
        String target = "pipeline: [[reserve]]\n";
        MigrationPlan plan = new MigrationPlan("pipeline: [[reserve, authorize]]\n", target, CHECK);
        String path = plan.changes().getFirst().path();
        ChangeDiff diff = plan.previewChange(path, SKIP_ADDITION, true, CHECK);
        assertEquals(diff.before(), diff.after());
        assertEquals(target, plan.preview(Map.of(path, SKIP_ADDITION), false, CHECK).text());
    }

    /** В обоих режимах создания файла пропуск всех полей исключает также родительские блоки и литералы. */
    @Test
    void omitsMissingFileWhenAllKeysAreSkipped() {
        String source = "# header\nconfig: |\n  server:\n    port: 80\n  host: dev\n";
        for (AdditionMode mode : List.of(AdditionMode.KEYS, AdditionMode.COPY)) {
            MigrationPlan plan = new MigrationPlan(source, null, Choice.PLACEHOLDER_TEXT, mode, CHECK);
            Preview partial = plan.preview(Map.of("$.config.server.port", SKIP_ADDITION, "$.config.host", TAKE_REFERENCE), true, CHECK);
            assertEquals("# header\nconfig: |\n  host: dev\n", partial.text());
            assertFalse(partial.skipped());
            Preview all = plan.preview(Map.of("$.config.server.port", SKIP_ADDITION, "$.config.host", SKIP_ADDITION), true, CHECK);
            assertTrue(all.skipped());
            assertEquals("", all.text());
            assertEquals(0, all.unresolved());
        }
    }

    /** Пропущенный новый файл отличается от пустого эталона и от существующего файла с комментарием. */
    @Test
    void distinguishesSkippedAndEmptyFiles() {
        Map<String, Decision> skipRoot = Map.of("$", SKIP_ADDITION);
        assertTrue(new MigrationPlan("flag: true", "", CHECK).preview(skipRoot, true, CHECK).skipped());
        assertFalse(new MigrationPlan("", "", CHECK).preview(Map.of(), true, CHECK).skipped());
        MigrationPlan existing = new MigrationPlan("flag: true", "# local\n", CHECK);
        assertEquals("# local\n", existing.preview(skipRoot, true, CHECK).text());
    }

    /** Для пустого объекта JS пропуск в редактируемой копии убирает и обёртку скрипта. */
    @Test
    void skipsEmptyScriptInEditableCopy() {
        MigrationPlan plan = MigrationPlan.editableCopy("script: |\n  window.config = {};\n", CHECK);
        assertTrue(plan.previewChange("$.script", SKIP_ADDITION, true, CHECK).after().isEmpty());
        assertTrue(plan.preview(Map.of("$.script", SKIP_ADDITION), true, CHECK).skipped());
    }
}
