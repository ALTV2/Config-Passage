package dev.configpassage.core.migration;

import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.yaml.YamlDocument;
import dev.configpassage.core.yaml.YamlKeys;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static dev.configpassage.core.enums.Choice.*;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет структурные изменения внутри литералов и сохранение локальных значений. */
class EmbeddedYamlTest {
    private static final Runnable CHECK = () -> {};
    private static final String CONFIG = "$.data[\"config.yaml\"]";
    private static final String EMPTY_DATA = "apiVersion: v1\nkind: ConfigMap\ndata: {}\n";

    /** Возвращает ConfigMap с указанным литеральным полем и маркером завершающих переводов строк. */
    private static String config(String key, String marker, String body) {
        return "apiVersion: v1\nkind: ConfigMap\ndata:\n  " + key + ": " + marker + "\n" + body.indent(4);
    }

    /** Читает фактическую строку из внешнего YAML, включая значимые конечные LF. */
    private static String value(String document, String key) {
        YamlDocument.Node data = YamlKeys.entries(YamlDocument.parse(document, CHECK).root).get("data").value();
        return YamlKeys.entries(data).get(key).value().value;
    }

    /** Новое поле требует решения, старое удаляется, локальный порт и комментарий сохраняются. */
    @Test
    void selectsNewFieldAndKeepsLocalValuesAndComments() {
        String ref = config("config.yaml", "|", "server:\n  port: 8080\n  host: dev\n  tls: true");
        String target = config("config.yaml", "|", "server:\n  port: 8181\n  host: test # local\n  legacy: 2");
        MigrationPlan plan = new MigrationPlan(ref, target, CHECK);
        String path = CONFIG + ".server.tls";

        assertEquals(List.of(path), plan.changes().stream().map(Change::path).toList());
        assertEquals("tls: true\n", plan.changes().getFirst().referenceSnippet());
        assertEquals(1, plan.preview(Map.of(), false, CHECK).unresolved());
        MigrationPlan.Preview preview = plan.preview(Map.of(path, new Decision(CUSTOM, "false")), false, CHECK);

        assertEquals(0, preview.unresolved());
        assertEquals("server:\n  port: 8181\n  host: test # local\n  tls: false\n", value(preview.text(), "config.yaml"));
        assertTrue(preview.text().contains("config.yaml: |"));
    }

    /** Именованные записи сопоставляются при перестановке; заглушка заполняет только новую позицию. */
    @Test
    void matchesListsInsideNamedLiteralFile() {
        String ref = config("config.yaml", "|-", "- {name: api, delays: [1, 3, 8]}\n- {name: jobs}");
        String target = config("config.yaml", "|-", "- {name: jobs}\n- {name: api, delays: [1, 5]}");
        MigrationPlan plan = new MigrationPlan(ref, target, CHECK);

        assertEquals(List.of(CONFIG + "[1].delays[+2]"), plan.changes().stream().map(Change::path).toList());
        Change change = plan.changes().getFirst();

        assertTrue(change.displayPath().contains("api"));
        assertEquals(target, plan.preview(Map.of(), false, CHECK).text());
        MigrationPlan.Preview preview = plan.preview(Map.of(change.path(), new Decision(PLACEHOLDER)), true, CHECK);
        List<YamlDocument.Node> items = YamlDocument.parse(value(preview.text(), "config.yaml"), CHECK).root.children();
        Map<String, YamlKeys.Entry> api = YamlKeys.entries(items.getFirst());

        assertEquals("api", api.get("name").value().value);
        assertEquals(List.of("1", "5", "TODO MOCK"), api.get("delays").value().children().stream().map(node -> node.value).toList());
    }

    /** При добавлении сохраняются ноль, один или несколько завершающих LF целевой строки. */
    @Test
    void preservesTargetChomping() {
        for (String marker : List.of("|-", "|", "|+")) {
            String tail = marker.equals("|+") ? "\n\n\n" : "\n";
            String ref = config("values.YML", "|", "port: 8080\nextra: 42");
            String target = config("values.YML", marker, "port: 8181" + tail);
            MigrationPlan plan = new MigrationPlan(ref, target, CHECK);
            Map<String, Decision> decision = Map.of("$.data[\"values.YML\"].extra", new Decision(REFERENCE));
            String expected = value(target, "values.YML").replace("8181", "8181\nextra: 42");
            assertEquals(expected, value(plan.preview(decision, false, CHECK).text(), "values.YML"), marker);
        }
    }

    /** Ошибочный, неподдерживаемый и скалярный внутренний YAML сохраняется как имеющаяся строка. */
    @Test
    void preservesTextWhenNestedYamlCannotBeCompared() {
        String valid = config("config.yaml", "|", "port: 8181");

        for (String inner : List.of("a: [", "a: 1\na: 2", "---\na: 1\n---\nb: 2", "a: &x 1\nb: *x", "only text")) {
            String literal = config("config.yaml", "|", inner);
            for (List<String> pair : List.of(List.of(valid, literal), List.of(literal, valid))) {
                MigrationPlan plan = new MigrationPlan(pair.getFirst(), pair.getLast(), CHECK);
                assertTrue(plan.changes().isEmpty(), inner);
                assertEquals(pair.getLast(), plan.preview(Map.of(), true, CHECK).text());
            }
        }
    }

    /** При разных видах корня внутреннего документа сохраняется целевая коллекция. */
    @Test
    void keepsExistingRootCollectionType() {
        String ref = config("config.yaml", "|-", "[one, two]");
        String target = config("config.yaml", "|-", "server: local");
        MigrationPlan plan = new MigrationPlan(ref, target, CHECK);

        assertTrue(plan.changes().isEmpty());
        assertEquals(target, plan.preview(Map.of(), true, CHECK).text());
    }

    /** Решение о вложенном YAML зависит от содержимого обеих строк при любом имени поля. */
    @Test
    void detectsYamlByContentsInAnyLiteralField() {
        for (String key : List.of("settings", "настройки", "nginx.conf", "app.ini")) {
            MigrationPlan plan = new MigrationPlan(config(key, "|-", "port: 80\nsecure: true"), config(key, "|-", "port: 88"), CHECK);
            String field = key.contains(".") ? "$.data[\"" + key + "\"]" : "$.data." + key;
            assertEquals(List.of(field + ".secure"), plan.changes().stream().map(Change::path).toList());
        }
    }

    /** Добавление проходит сквозь корневой литерал, строку списка и вложенное строковое поле. */
    @Test
    void expandsRootAndNestedListLiteral() {
        String target = "|\n  - |\n    nested: |-\n      port: 88\n";
        String ref = target.replace("port: 88", "port: 80\n      secure: true");
        MigrationPlan plan = new MigrationPlan(ref, target, CHECK);
        String path = "$[0].nested.secure";

        assertEquals(List.of(path), plan.changes().stream().map(Change::path).toList());
        String applied = plan.preview(Map.of(path, new Decision(REFERENCE)), false, CHECK).text();
        String items = YamlDocument.parse(applied, CHECK).root.value;
        String item = YamlDocument.parse(items, CHECK).root.children().getFirst().value;

        assertEquals("port: 88\nsecure: true", YamlKeys.entries(YamlDocument.parse(item, CHECK).root).get("nested").value().value);
    }

    /** Перемещённые текстовые конфиги распознаются по имени, а локальные порты сохраняются. */
    @Test
    void matchesMovedLiteralClientsByInnerName() {
        String ref = "- |\n  name: api\n  port: 80\n  tls: true\n- |\n  name: jobs\n  port: 90\n";
        String target = "- |\n  name: jobs\n  port: 99\n- |\n  name: api\n  port: 88\n";
        MigrationPlan plan = new MigrationPlan(ref, target, CHECK);

        assertEquals(List.of("$[1] (name=\"api\").tls"), plan.changes().stream().map(Change::displayPath).toList());
        MigrationPlan.Preview applied = plan.preview(Map.of("$[1].tls", new Decision(REFERENCE)), true, CHECK);
        List<YamlDocument.Node> clients = YamlDocument.parse(applied.text(), CHECK).root.children();

        assertEquals(List.of("name: api\nport: 88\ntls: true\n", "name: jobs\nport: 99\n"),
                clients.stream().map(client -> client.value).toList());
    }

    /** Различие комментариев внутри строки сохраняет исходный текст контура. */
    @Test
    void keepsTargetWhenOnlyEmbeddedCommentsDiffer() {
        String ref = config("settings", "|", "port: 80 # dev");
        String target = config("settings", "|", "port: 80 # test");
        MigrationPlan plan = new MigrationPlan(ref, target, CHECK);

        assertTrue(plan.changes().isEmpty());
        assertEquals(target, plan.preview(Map.of(), true, CHECK).text());
    }

    /** Скрипт, nginx и INI копируются целиком при первом добавлении и сохраняются при повторном сравнении. */
    @Test
    void keepsOtherFormatsAsPlainText() {
        Map<String, String> files = Map.of("startup.sh", "echo ready", "nginx.conf", "server {\n  listen 80;\n}", "app.ini", "[server]\nport=80");

        for (Map.Entry<String, String> file : files.entrySet()) {
            String ref = config(file.getKey(), "|-", file.getValue());
            MigrationPlan plan = new MigrationPlan(ref, EMPTY_DATA, CHECK);
            Change change = plan.changes().getFirst();
            assertEquals(1, plan.changes().size());
            assertTrue(change.literalText());
            assertEquals(file.getValue(), change.referenceSnippet());
            String copied = plan.preview(Map.of(change.path(), new Decision(REFERENCE)), true, CHECK).text();
            assertEquals(file.getValue(), value(copied, file.getKey()));
            MigrationPlan refresh = new MigrationPlan(config(file.getKey(), "|-", "other contents"), copied, CHECK);
            assertEquals(copied, refresh.preview(Map.of(), true, CHECK).text());
        }
    }

    /** Ручной текст добавления остаётся строкой, даже похожий на YAML или состоящий из пустых строк. */
    @Test
    void keepsRawTextAsStringAcrossDiffAndManualInput() {
        String ref = config("startup.sh", "|", "echo ready\n# dev");
        MigrationPlan plan = new MigrationPlan(ref, EMPTY_DATA, CHECK);
        Change change = plan.changes().getFirst();

        assertTrue(change.literalText());
        assertEquals("echo ready\n# dev\n", change.referenceSnippet());

        for (String raw : List.of("", "null", "false", "# comment\n\n", "[unclosed", "  keep leading and trailing  \n")) {
            String result = plan.preview(Map.of(change.path(), Decision.text(raw)), false, CHECK).text();
            YamlDocument.Node data = YamlKeys.entries(YamlDocument.parse(result, CHECK).root).get("data").value();
            YamlDocument.Node script = YamlKeys.entries(data).get("startup.sh").value();
            assertEquals("tag:yaml.org,2002:str", script.tag);
            assertEquals(raw, script.value);
        }
    }

    /** Свёрнутая строка сохраняется целиком, а для отсутствующего файла предлагается одно решение. */
    @Test
    void distinguishesFoldedAndMissingFile() {
        String ref = config("config.yaml", "|", "a: 1");
        String folded = config("config.yaml", ">", "a: 2");
        MigrationPlan existing = new MigrationPlan(ref, folded, CHECK);

        assertTrue(existing.changes().isEmpty());
        assertEquals(folded, existing.preview(Map.of(), false, CHECK).text());
        MigrationPlan added = new MigrationPlan(ref, EMPTY_DATA, CHECK);

        assertEquals(List.of(CONFIG), added.changes().stream().map(Change::path).toList());
        assertEquals("a: 1\n", value(added.preview(Map.of(CONFIG, new Decision(REFERENCE)), false, CHECK).text(), "config.yaml"));
    }
}
