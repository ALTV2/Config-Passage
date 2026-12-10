package dev.configpassage.core.migration;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.migration.MigrationPlan.ListItemDiff;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Проверяет выбор одного шага внутри списка списков и отличие этого действия от вставки целой группы. */
class NestedListPreviewTest {
    private static final Runnable CHECK = () -> {};
    private static final String SOURCE = """
            pipeline:
              - [validate, price]
              - [reserve]
              - [reserve, authorize]
              - [persist, publish]
            """;
    private static final String PATH = "$.pipeline[2][+1]";

    /** Два одинаковых шага reserve требуют однозначного выбора позиции и ручного ввода именно дочернего элемента. */
    @Test
    void addsOneOperationToTheSecondReserveGroup() {
        String target = SOURCE.replace(", authorize", "");
        MigrationPlan plan = new MigrationPlan(SOURCE, target, "TEAM MOCK", CHECK);
        Change change = plan.changes().getFirst();

        assertEquals(1, plan.changes().size());
        assertTrue(plan.nestedListAddition(PATH));
        assertEquals(PATH, change.path());
        assertEquals("$.pipeline[2][1]", change.referencePath());
        assertEquals(PATH + " · authorize", change.displayPath());
        assertEquals("authorize", change.reference());
        assertEquals(new ListItemDiff("- [reserve]\n", "- [reserve, authorize]\n"),
                plan.previewListItem(PATH, null, true, CHECK));
        assertEquals(SOURCE, plan.preview(Map.of(PATH, new Decision(Choice.REFERENCE)), true, CHECK).text());
    }

    /** Своё значение и заглушка заменяют единственную операцию и в локальном diff, и в полном целевом файле. */
    @Test
    void customAndPlaceholderUpdateOnlyTheAddedItem() {
        MigrationPlan plan = new MigrationPlan(SOURCE, SOURCE.replace(", authorize", ""), "TEAM MOCK", CHECK);
        Map<Decision, String> choices = Map.of(new Decision(Choice.CUSTOM, "audit"), "audit",
                new Decision(Choice.PLACEHOLDER), "TEAM MOCK");

        choices.forEach((decision, expected) -> {
            assertEquals(new ListItemDiff("- [reserve]\n", "- [reserve, " + expected + "]\n"),
                    plan.previewListItem(PATH, decision, true, CHECK));
            assertEquals(SOURCE.replace("authorize", expected), plan.preview(Map.of(PATH, decision), true, CHECK).text());
        });
    }

    /** Соседние нерешённые добавления и удаления не попадают в diff шага, а смена порядка меняет место вставки. */
    @Test
    void showsTargetValuesAndOnlyTheSelectedInsertionInBothOrders() {
        String source = "pipeline: [[reserve, authorize, new-sibling, next, finish, 30]]";
        String target = "pipeline: [[reserve, next, old-sibling, finish, 90]]";
        String path = "$.pipeline[0][+1]";
        MigrationPlan plan = new MigrationPlan(source, target, CHECK);
        String before = "- [reserve, next, old-sibling, finish, 90]\n";

        assertEquals(new ListItemDiff(before, "- [reserve, authorize, next, old-sibling, finish, 90]\n"),
                plan.previewListItem(path, null, true, CHECK));
        assertEquals(new ListItemDiff(before, "- [reserve, next, old-sibling, finish, 90, authorize]\n"),
                plan.previewListItem(path, null, false, CHECK));
    }

    /** Одна группа reserve в цели занимает ровно одну строку. Вторая строка эталона добавляется целиком. */
    @Test
    void distinguishesANewGroupFromAnAdditionInsideOne() {
        String target = SOURCE.replace("  - [reserve, authorize]\n", "");
        MigrationPlan plan = new MigrationPlan(SOURCE, target, CHECK);
        Change change = plan.changes().getFirst();

        assertEquals(1, plan.changes().size());
        assertFalse(plan.nestedListAddition(change.path()));
        assertEquals("$.pipeline[+2] · [reserve, authorize]", change.displayPath());
        assertEquals("- [reserve, authorize]\n", change.referenceSnippet());
        assertEquals(SOURCE, plan.preview(Map.of(change.path(), new Decision(Choice.REFERENCE)), true, CHECK).text());
    }

    /** Обычный плоский список и длинный либо многострочный текст не получают подпись с содержимым YAML. */
    @Test
    void keepsPlainListLabelsAndOmitsLongOrMultilineValues() {
        MigrationPlan flat = new MigrationPlan("list: [x, authorize]", "list: [x]", CHECK);
        Change plain = flat.changes().getFirst();
        assertFalse(flat.nestedListAddition(plain.path()));
        assertEquals(plain.path(), plain.displayPath());
        assertEquals("- authorize\n", plain.referenceSnippet());

        for (String value : new String[]{"x".repeat(81), "\"first\\nsecond\"", "\"a\\tb\""}) {
            MigrationPlan nested = new MigrationPlan("list: [[x, " + value + "]]", "list: [[x]]", CHECK);
            Change addition = nested.changes().getFirst();
            assertEquals(addition.path(), addition.displayPath());
        }
    }
}
