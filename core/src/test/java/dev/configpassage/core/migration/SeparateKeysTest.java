package dev.configpassage.core.migration;

import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.migration.MigrationPlan.Preview;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static dev.configpassage.core.enums.Choice.*;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет выбор по ключам от построения строк до сборки документа для каждого контура. */
class SeparateKeysTest {
    private static final Runnable CHECK = () -> {};
    private static final Decision ACCEPT = new Decision(REFERENCE);
    private static final String CONFIG = """
            service:
              auth:
                user: {{ .sdfds }}
                port: 8080
              hosts: [{name: api}, {name: worker}]
              extra: {}
            """;

    /** Строит такой же план, как таблица с включённым разделением новых блоков. */
    private static MigrationPlan keys(String reference, String target) {
        return new MigrationPlan(reference, target, "TODO MOCK", AdditionMode.KEYS, CHECK);
    }

    /** Проверяет реальные адреса строк. У переупорядоченных списков адрес ячейки может отличаться. */
    private static List<String> rows(MigrationPlan plan) {
        return plan.changes().stream().map(Change::referencePath).toList();
    }

    /** Одна строка на конечное поле, пустую коллекцию или весь массив. Пустые предки не попадают в черновик. */
    @Test
    void splitsMapsAndAssemblesOnlySelectedValues() {
        MigrationPlan plan = keys(CONFIG, "{}\n");
        assertEquals(List.of("$.service.auth.user", "$.service.auth.port", "$.service.hosts", "$.service.extra"), rows(plan));
        assertEquals("{}\n", plan.preview(Map.of(), false, CHECK).text());
        Preview partial = plan.preview(Map.of("$.service.auth.user", ACCEPT), false, CHECK);
        assertEquals(3, partial.unresolved());
        assertTrue(partial.text().contains("user: {{ .sdfds }}"), partial.text());
        assertFalse(partial.text().contains("hosts"));
        Preview complete = plan.preview(Map.of("$.service.auth.user", ACCEPT, "$.service.auth.port", new Decision(CUSTOM, "9000"),
                "$.service.hosts", ACCEPT, "$.service.extra", new Decision(PLACEHOLDER)), true, CHECK);
        assertEquals(0, complete.unresolved());
        assertTrue(complete.text().contains("port: 9000"), complete.text());
        assertTrue(complete.text().contains("hosts: [{name: api}, {name: worker}]"), complete.text());
        assertTrue(complete.text().contains("extra: TODO MOCK"), complete.text());
    }

    /** Новая копия требует явного выбора и сохраняет заголовок. В прежнем режиме значения наследуются. */
    @Test
    void newFileAndLegacyModes() {
        String reference = "# header\n" + CONFIG;
        MigrationPlan plan = keys(reference, null);
        assertEquals(4, plan.preview(Map.of(), false, CHECK).unresolved());
        assertEquals(List.of("$.service"), rows(new MigrationPlan(reference, "{}", CHECK)));
        assertEquals(0, MigrationPlan.editableCopy(reference, CHECK).preview(Map.of(), false, CHECK).unresolved());
        Preview preview = plan.preview(Map.of("$.service.auth.port", new Decision(CUSTOM, "8081")), true, CHECK);
        assertTrue(preview.text().startsWith("# header\nservice:"), preview.text());
    }

    /** Выбор в новом литерале идёт по внутренним ключам, существующий соседний контур сохраняет своё значение. */
    @Test
    void splitsMissingLiteralAndIndexesExistingSibling() {
        String reference = "data:\n  config.yaml: |\n    server:\n      host: {{ .host }}\n      port: 80\n";
        String host = "$.data[\"config.yaml\"].server.host";
        String port = "$.data[\"config.yaml\"].server.port";
        MigrationPlan plan = keys(reference, "data: {}\n");
        assertEquals(List.of(host, port), rows(plan));
        assertEquals(reference, plan.preview(Map.of(host, ACCEPT, port, ACCEPT), true, CHECK).text());
        String result = plan.preview(Map.of(host, ACCEPT, port, new Decision(CUSTOM, "9090")), true, CHECK).text();
        assertEquals(reference.replace("80", "9090"), result);
        MigrationPlan other = keys(reference, reference).forTable(Set.of(host, port), CHECK);
        assertEquals("80", other.existing(port).summary());
        assertEquals(reference, other.preview(Map.of(), true, CHECK).text());
    }

    /** Новая запись списка переносится целиком. Изменения в уже сопоставленной записи сохраняют прежнюю детализацию. */
    @Test
    void doesNotSplitAddedListMembers() {
        String reference = "clients:\n  - name: api\n    retry: 3\n  - name: worker\n    timeout: 5\n";
        MigrationPlan plan = keys(reference, "clients:\n  - name: api\n");
        assertEquals(List.of("$.clients[0].retry", "$.clients[1]"), rows(plan));
        assertEquals(List.of("$"), rows(keys("[1, 2]", null)));
    }
}
