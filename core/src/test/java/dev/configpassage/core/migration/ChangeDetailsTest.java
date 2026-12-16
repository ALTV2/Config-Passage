package dev.configpassage.core.migration;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.yaml.YamlDocument;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Проверяет подпись и фрагмент YAML для одного нового узла. */
class ChangeDetailsTest {
    /** Возвращает единственную новую ветку и проверяет её путь. */
    private static Change added(String reference, String target, String path) {
        List<Change> changes = new MigrationPlan(reference, target, () -> {}).changes();

        assertEquals(List.of(path), changes.stream().map(Change::path).toList());
        return changes.getFirst();
    }

    /** После перестановки путь нового поля содержит имя клиента и его исходную позицию в цели. */
    @Test
    void movedClientShowsOneFieldWithIdentity() {
        String ref = "clients: [{name: billing, port: '8', active: false}, {name: stock}]";
        String target = "clients: [{name: stock}, {name: billing, active: true}]";
        Change item = added(ref, target, "$.clients[1].port");

        assertEquals("$.clients[1] (name=\"billing\").port", item.displayPath());
        assertEquals("port: '8'\n", item.referenceSnippet());
        assertEquals("'8'", item.reference());
    }

    /** Одноимённые объект и литерал после перестановки сохраняют свои порты и получают собственные новые поля. */
    @Test
    void distinguishesLiteralAndNativeClientsWithTheSameName() {
        String ref = "- name: api\n  port: 2\n  tls: true\n- |\n  name: api\n  port: 1\n  auth: false\n";
        String target = "- |\n  name: api\n  port: 2\n- name: api\n  port: 1\n";
        MigrationPlan plan = new MigrationPlan(ref, target, () -> {});

        assertEquals(List.of("$[1] (name=\"api\").tls", "$[0] (name=\"api\").auth"),
                plan.changes().stream().map(Change::displayPath).toList());
        List<YamlDocument.Node> clients = YamlDocument.parse(plan.preview(Map.of(), true, () -> {}).text(), () -> {}).root.children();

        assertEquals(Kind.MAP, clients.getFirst().kind);
        assertEquals("1", clients.getFirst().children().getLast().value);
        assertTrue(clients.getLast().isLiteralString());
        assertEquals("name: api\nport: 2\n", clients.getLast().value);
    }

    /** Смена скрипта на текст конфигурации на той же позиции оставляет исходный скрипт цели. */
    @Test
    void existingListScriptRemainsOpaque() {
        String target = "- |\n  echo ready\n";
        MigrationPlan plan = new MigrationPlan("- |\n  name: api\n", target, () -> {});

        assertTrue(plan.changes().isEmpty());
        assertEquals(target, plan.preview(Map.of(), false, () -> {}).text());
    }

    /** Целиком добавленная ветка видна без соседнего поля с другим значением. */
    @Test
    void newBranchIncludesItsSubtree() {
        Change item = added("other: 2\nsection:\n  one: null\n  two: [a, b]\n", "other: 3", "$.section");

        assertEquals("$.section", item.displayPath());
        assertEquals("section:\n  one: null\n  two: [a, b]\n", item.referenceSnippet());
    }

    /** Повтор значения в массиве даёт одно решение на добавленное вхождение. */
    @Test
    void showsOnlyExtraOccurrenceOfDuplicate() {
        Change added = added("v: [7, 9, 9]", "v: [7, 9]", "$.v[+2]");

        assertEquals("- 9\n", added.referenceSnippet());
        MigrationPlan removed = new MigrationPlan("v: [7, 9]", "v: [7, 9, 9]", () -> {});

        assertEquals(List.of("$.v[2]"), removed.changes().stream().map(Change::path).toList());
        assertTrue(removed.changes().getFirst().removal());
        Map<String, MigrationPlan.Decision> choice = Map.of("$.v[2]", new MigrationPlan.Decision(Choice.DELETE));
        YamlDocument.Node values = YamlDocument.parse(removed.preview(choice, true, () -> {}).text(), () -> {}).root.children().getLast();

        assertEquals(List.of("7", "9"), values.children().stream().map(node -> node.value).toList());
    }

    /** Подпись пути различает вложенный идентификатор, точку в имени поля и новый элемент списка. */
    @Test
    void nestedMetadataAndEscapedKeysRemainReadable() {
        String ref = "{'a.b': [[{metadata: {name: api}, ports: [1, 2]}]]}";
        Change item = added(ref, ref.replace("1, 2", "1"), "$[\"a.b\"][0][0].ports[+1]");

        assertEquals("$[\"a.b\"][0][0] (metadata.name=\"api\").ports[+1]", item.displayPath());
        assertEquals("- 2\n", item.referenceSnippet());
    }

    /** Добавление null в пустой документ явно показывает значение корня. */
    @Test
    void rendersExplicitNullRoot() {
        Change item = added("null", "# empty", "$");

        assertEquals("$", item.displayPath());
        assertEquals("null\n", item.referenceSnippet());
    }

    /** Новый многострочный литерал показывает полный текст с завершающими LF. */
    @Test
    void multilineDiffShowsUnabbreviatedText() {
        String body = "a".repeat(350);
        Change item = added("message: |+\n  " + body + "\n\nnext: 1", "next: 2", "$.message");

        assertTrue(item.literalText());
        assertEquals(body + "\n\n", item.referenceSnippet());
    }
}
