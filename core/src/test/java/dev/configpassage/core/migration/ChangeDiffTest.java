package dev.configpassage.core.migration;

import dev.configpassage.core.migration.MigrationPlan.ChangeDiff;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import org.junit.jupiter.api.Test;

import static dev.configpassage.core.enums.Choice.CUSTOM;
import static dev.configpassage.core.migration.MigrationFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет текст обеих сторон сравнения одного параметра, включая родителей из встроенных YAML. */
class ChangeDiffTest {
    private static final String BURST = "$.data[\"runtime.yaml\"].plugins[\"rules.yaml\"].routing.limits.burst";
    private static final String ANCESTORS = """
            data:
              runtime.yaml: |
                plugins:
                  rules.yaml: |
                    routing:
                      limits:
            """;

    /** В ConfigMap две границы литералов и все родители остаются контекстом при каждом варианте решения. */
    @Test
    void showsOnlyBurstAsAddedInsideTwoLiterals() {
        String reference = ANCESTORS + "            rate: 30\n            burst: 18\n            timeout: 5\n";
        String target = ANCESTORS + "            rate: 60\n";
        MigrationPlan plan = new MigrationPlan(reference, target, "TEAM MOCK", CHECK);

        assertBurst(plan.previewChange(BURST, null, true, CHECK), "18");
        assertBurst(plan.previewChange(BURST, TAKE_REFERENCE, true, CHECK), "18");
        assertBurst(plan.previewChange(BURST, new Decision(CUSTOM, "42"), true, CHECK), "42");
        assertBurst(plan.previewChange(BURST, USE_PLACEHOLDER, false, CHECK), "TEAM MOCK");
    }

    /** Если удалить одну добавленную строку, оба редактора должны показывать один и тот же YAML. */
    private static void assertBurst(ChangeDiff diff, String expectedValue) {
        assertEquals(ANCESTORS.stripTrailing(), diff.before().stripTrailing());
        assertEquals(ANCESTORS + "            burst: " + expectedValue, diff.after().stripTrailing());
    }

    /** Сохраняет показ всей выбранной группы списка вместе с её родителями и локальными значениями. */
    @Test
    void includesAncestorsOfListGroupAndKeepsTargetOrder() {
        String ref = "orders:\n  pipeline:\n    - [validate]\n    - [reserve, authorize, next, finish, 30]\n";
        String target = ref.replace("authorize, ", "").replace("30", "90");
        MigrationPlan plan = new MigrationPlan(ref, target, CHECK);
        String path = "$.orders.pipeline[1][+1]";

        ChangeDiff ordered = plan.previewChange(path, null, true, CHECK);
        String before = ordered.before().stripTrailing();
        assertTrue(before.matches("orders:\\n +pipeline:\\n +- \\[reserve, next, finish, 90\\]"), before);
        assertEquals(before.replace("reserve, next", "reserve, authorize, next"), ordered.after().stripTrailing());

        ChangeDiff appended = plan.previewChange(path, new Decision(CUSTOM, "audit"), false, CHECK);
        assertEquals(before, appended.before().stripTrailing());
        assertEquals(before.replace("90]", "90, audit]"), appended.after().stripTrailing());
    }

    /** При создании целого файла левая сторона пуста, правая содержит всё первое значение вместе с потомками. */
    @Test
    void showsNewRootInFull() {
        String yaml = "orders:\n  limit: 18\n";
        MigrationPlan plan = new MigrationPlan(yaml, "", CHECK);
        ChangeDiff diff = plan.previewChange("$", null, false, CHECK);

        assertTrue(diff.before().isEmpty());
        assertEquals(yaml.stripTrailing(), diff.after().stripTrailing());
    }

    /** В режиме редактирования копии сравнивает исходное и ручное значение одного поля по тому же адресу. */
    @Test
    void comparesChosenFieldAgainstItsOriginalValueInEditableCopy() {
        MigrationPlan plan = MigrationPlan.editableCopy("db:\n  pool:\n    max: 20\n    min: 5\n", CHECK);
        ChangeDiff diff = plan.previewChange("$.db.pool.max", new Decision(CUSTOM, "64"), false, CHECK);

        assertEquals("db:\n  pool:\n    max: 20", diff.before().stripTrailing());
        assertEquals(diff.before().replace("max: 20", "max: 64"), diff.after());
    }
}
