package dev.configpassage.core.migration;

import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Проверяет точное оформление и отсутствие повторной записи при следующем сравнении. */
class ReferenceLayoutTest {
    private static final Runnable CHECK = () -> {};

    /** Дополняет цель, затем заново читает полученный текст без переноса решений между запусками. */
    private static void migrate(String reference, String target, String expected) {
        MigrationPlan plan = new MigrationPlan(reference, target, "TODO", AdditionMode.KEYS, CHECK);
        Map<String, Decision> choices = new HashMap<>();
        for (Change change : plan.changes()) choices.put(change.path(), new Decision(Choice.REFERENCE));
        assertTrue(plan.needsMigration(true));
        String result = plan.preview(choices, true, CHECK).text();
        assertEquals(expected, result);
        MigrationPlan next = new MigrationPlan(reference, result, CHECK);
        assertFalse(next.needsMigration(true), result);
        assertEquals(result, next.preview(Map.of(), true, CHECK).text());
    }

    /** Пустые строки следуют за ключом, а примечания и существующие значения принадлежат цели. */
    @Test
    void alignsSectionsAndComments() {
        String ref = "api:\n    port: 80\n\n    host: dev\n\n\nlogging:\n    level: debug\n";
        String target = "# test\n# logging\nlogging:\n  level: warn\napi:\n  host: test\n  port: 8080 # local\n";
        String expected = "# test\n# logging\napi:\n    port: 8080 # local\n\n    host: test\n\n\nlogging:\n    level: warn\n";
        migrate(ref, target, expected);
        migrate("a: 0\n\nb: 1\n", "a: 9\n# local\nb: 2\n", "a: 9\n\n# local\nb: 2\n");
    }

    /** Отступы и интервалы можно синхронизировать даже при отсутствии новых значений. */
    @Test
    void formatsOnlyWhenOrderingIsEnabled() {
        String ref = "api:\n    port: 80\n\n    host: dev\n";
        String target = "api:\n  port: 90\n  host: test\n";
        MigrationPlan plan = new MigrationPlan(ref, target, CHECK);
        assertFalse(plan.needsMigration(false));
        assertEquals(target, plan.preview(Map.of(), false, CHECK).text());
        migrate(ref, target, "api:\n    port: 90\n\n    host: test\n");
    }

    /** Внутренний и внешний YAML могут иметь свои отступы. Новые поля не должны требовать второго прохода. */
    @Test
    void formatsEmbeddedConfigAndItsLiteral() {
        String ref = "host: dev\n\n\ndata:\n    config: |\n        ms:\n            host: dev\n\n            p: 10\n\n"
                + "        enabled: true\n\n    api: v1\n";
        String target = "data:\n  api: v2\n  config: |\n    ms:\n      host: test\nhost: test\n";
        migrate(ref, target, ref.replace("dev", "test").replace("v1", "v2"));
    }

    /** Отступы внутри списка и расстояния между его элементами учитываются и при перестановке объектов. */
    @Test
    void ordersObjectArraysAndNestedLists() {
        String ref = """
                api:
                    -   name: foo

                        props:
                            host: 1
                            mode: 2

                    - name: bar
                      props:
                          port: 44

                groups:
                - - first
                  - second

                - - other
                """;
        String target = "groups: [[first, second], [other]]\napi:\n  - name: bar\n    props: {port: 55}\n"
                + "  - name: foo\n    props:\n      host: 45\n";
        migrate(ref, target, ref.replace("host: 1", "host: 45").replace("44", "55"));
    }

    /** Интервал после литерала с сохранением пустых строк является значением, а не оформлением. */
    @Test
    void preservesLiteralTextAndItsTrailingBreaks() {
        String ref = "api: |\n    echo dev\nfoo: 1\n";
        migrate(ref, "api: |+\n  echo ok\n\nfoo: 2\n", "api: |+\n    echo ok\n\nfoo: 2\n");
        migrate("a: |\n    echo hi\n\nb: 0\n", "a: |\n  echo local\nb: 1\n", "a: |\n    echo local\n\nb: 1\n");
    }

    /** Пропущенное поле не занимает строку и не сдвигает интервал следующего выбранного ключа. */
    @Test
    void skipsMissingSiblingsWithoutLeavingHoles() {
        MigrationPlan plan = new MigrationPlan("a: 1\n\nskip: 2\n\n\nlast: 3\n", "a: 9\n", CHECK);
        String partial = plan.preview(Map.of("$.last", new Decision(Choice.REFERENCE)), true, CHECK).text();
        assertEquals("a: 9\n\n\nlast: 3\n", partial);
    }

    /** Последовательность из нескольких дефисов занимает одну строку и меняет отступ сразу на трёх уровнях. */
    @Test
    void nestedDashesUseOriginalCoordinates() {
        String ref = "items:\n    - - - name: x\n          foo: 2\n      - - name: y\n";
        String target = "items: [[[{name: x, foo: 5}], [{name: y}]]]\n";
        migrate(ref, target, ref.replace("foo: 2", "foo: 5"));
    }

    /** Переносы перед элементами, ключами и закрывающими скобками восстанавливаются без подмены значений. */
    @Test
    void multiLineFlowCollections() {
        String ref = "items: [\n    a,\n    b,\n\n    c\n  ]\nvars: {\n  host: dev,\n  flag: true\n}\n";
        migrate(ref, "items: [a, b]\nvars: {host: test}\n", ref.replace("dev", "test"));
    }

    /** Комментарий после дефиса должен оставаться на месте и не создавать бесконечную «перестановку». */
    @Test
    void localCommentPreventsJoiningTheFirstFieldToItsDash() {
        String ref = "items:\n    - name: a\n    - name: b\n      port: 1\n";
        String target = "items:\n  - name: a\n  - # local\n    name: b\n    port: 9\n";
        migrate(ref, target, "items:\n    - name: a\n    - # local\n      name: b\n      port: 9\n");
    }

    /** У списка вровень с ключом следующий комментарий принадлежит полю словаря, а не списку. */
    @Test
    void preservesCommentAfterIndentlessList() {
        String ref = "api:\n    steps:\n    - first\n\n    next: true\n";
        String target = "api:\n  steps:\n    - first\n  # deploy\n  next: false\n";
        migrate(ref, target, "api:\n    steps:\n    - first\n\n    # deploy\n    next: false\n");
    }

    /** Значение из диалога или заглушка занимает ту же строку массива, что и в эталоне. */
    @Test
    void placesCustomValueAndPlaceholderInFlowArray() {
        String ref = "steps: [\n  validate,\n  price\n]\n";
        MigrationPlan plan = new MigrationPlan(ref, "steps: [validate]\n", CHECK);
        for (Choice choice : new Choice[]{Choice.PLACEHOLDER, Choice.CUSTOM}) {
            String result = plan.preview(Map.of("$.steps[+1]", new Decision(choice, "other")), true, CHECK).text();
            String value = choice == Choice.PLACEHOLDER ? Choice.PLACEHOLDER_TEXT : "other";
            assertEquals(ref.replace("price", value), result);
            assertFalse(new MigrationPlan(ref, result, CHECK).needsMigration(true));
        }
    }

    /** Собственный блок получает отступы с первого применения, но сохраняет все явно введённые ключи. */
    @Test
    void placesIndependentMappingWithoutChangingItsContents() {
        String ref = "api:\n    port: 8\n\n    tls: true\n";
        MigrationPlan plan = new MigrationPlan(ref, "{}\n", CHECK);
        Decision edit = new Decision(Choice.CUSTOM, "{tls: false, port: 88}");
        String result = plan.preview(Map.of("$.api", edit), true, CHECK).text();
        assertEquals("api:\n    port: 88\n\n    tls: false\n", result);
        assertFalse(new MigrationPlan(ref, result, CHECK).needsMigration(true));
        Decision custom = new Decision(Choice.CUSTOM, "own: true");
        assertEquals("api:\n    own: true\n", plan.preview(Map.of("$.api", custom), true, CHECK).text());
    }
}
