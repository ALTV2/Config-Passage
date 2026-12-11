package dev.configpassage.core.migration;

import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.yaml.YamlDocument;
import dev.configpassage.core.yaml.YamlKeys;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;

import static dev.configpassage.core.enums.Choice.*;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет перенос JavaScript внутри настоящих YAML-литералов без выполнения кода. */
class JavaScriptConfigTest {
    private static final Runnable CHECK = () -> {};
    private static final String CONFIG = "$.data[\"config.js\"]";

    /** Помещает весь скрипт в единственный литерал. */
    private static String yaml(String script) {
        return "data:\n  config.js: |\n" + script.indent(4);
    }

    /** Возвращает значение в том виде, в котором его получит приложение после чтения YAML. */
    private static String script(String yaml) {
        YamlDocument.Node data = YamlKeys.entries(YamlDocument.parse(yaml, CHECK).root).get("data").value();
        return YamlKeys.entries(data).get("config.js").value().value;
    }

    /** Пример с публикацией переменной в window. Путь строится от поля YAML без технического имени переменной. */
    @Test
    void migratesDataAndKeepsTargetWrapper() {
        String reference = yaml("const config = {\nparam: '22', api: {dev: true, retry: 3}\n};\n\nwindow.config = config");
        String target = yaml("// QA\nconst config = { api: {dev: false, old: 1}, param: '11' };\nwindow.config = config; // end");
        String path = CONFIG + ".api.retry";
        MigrationPlan plan = new MigrationPlan(reference, target, CHECK);
        assertEquals(List.of(path), plan.changes().stream().map(Change::path).toList());
        MigrationPlan.ChangeDiff diff = plan.previewChange(path, null, true, CHECK);
        assertTrue(diff.after().contains("config.js: |") && diff.after().contains("const config = {"));
        assertTrue(diff.after().contains("api: {") && diff.after().contains("retry: 3"));
        assertFalse(diff.before().contains("retry"));
        assertFalse(diff.after().contains("param"));
        assertTrue(diff.after().contains("window.config = config; // end"));

        String result = plan.preview(Map.of(path, new Decision(REFERENCE)), true, CHECK).text();
        String body = script(result);
        assertTrue(body.startsWith("// QA\nconst config = {") && body.endsWith(";\nwindow.config = config; // end\n"), body);
        assertTrue(body.contains("param: '11'") && body.contains("dev: false") && body.contains("retry: 3"), body);
        assertTrue(body.indexOf("param") < body.indexOf("api:") && !body.contains("old"), body);
        assertFalse(new MigrationPlan(reference, result, CHECK).needsMigration(true));
    }

    /** Значения пользователя и заглушки экранируются, объекты и списки остаются типизированными. */
    @Test
    void writesCustomValuesAndPlaceholderAsData() {
        String reference = yaml("window.config = { api: {}, marker: 0, 'foo.bar': '22' };");
        String target = yaml("window.config = {};");
        MigrationPlan plan = new MigrationPlan(reference, target, "QA \"mock\"\n\\path", CHECK);
        Map<String, Decision> decisions = Map.of(
                CONFIG + ".api", new Decision(CUSTOM, "host: 'test'\nports: [80, 443, null, false]"),
                CONFIG + ".marker", new Decision(PLACEHOLDER),
                CONFIG + "[\"foo.bar\"]", new Decision(REFERENCE));
        MigrationPlan.Preview preview = plan.preview(decisions, true, CHECK);
        String body = script(preview.text());
        assertEquals(0, preview.unresolved());
        assertTrue(body.contains("host: \"test\"") && body.contains("443") && body.contains("null") && body.contains("false"), body);
        assertTrue(body.contains("\"foo.bar\": \"22\"") && body.contains("marker: \"QA \\\"mock\\\"\\n\\\\path\""), body);
        assertEquals(3, MigrationPlan.editableCopy(preview.text(), CHECK).changes().stream()
                .filter(change -> !change.path().contains("ports")).count());
    }

    /** Списки объектов сопоставляются по имени. Обновление уезжает в правильный контур после перестановки. */
    @Test
    void matchesObjectsInReorderedArray() {
        String reference = yaml("export default [{name:'a', port:1, tls:true}, {name:'b', port:2}];");
        String target = yaml("export default [{name:'b', port:20}, {name:'a', port:10}];");
        MigrationPlan plan = new MigrationPlan(reference, target, CHECK);
        Change change = plan.changes().getFirst();
        assertEquals(CONFIG + "[1].tls", change.path());
        assertEquals(CONFIG + "[0].tls", change.referencePath());
        String result = plan.preview(Map.of(change.path(), new Decision(REFERENCE)), true, CHECK).text();
        String body = script(result);
        assertTrue(body.contains("port:10") && body.indexOf("port:10") < body.indexOf("port:20") && body.contains("tls: true"), body);
        assertFalse(new MigrationPlan(reference, result, CHECK).needsMigration(true));
    }

    /** Неподдерживаемые скрипты, повторные ключи и неоднозначное присваивание нельзя мигрировать частично. */
    @Test
    void keepsDynamicAndAmbiguousScriptsOpaqueInBothDirections() {
        String valid = yaml("const config = {a:1, enabled:true}; window.config = config;");
        for (String code : List.of("const config = {a: getPort()};", "window.cfg = {...defaults, a:2};",
                "window.cfg = {a:1, a:2}", "window.cfg = {a:1, __proto__: {}}", "window.cfg = {a:1}; run()",
                "const config = {a:1}; window.config = other", "window.cfg = {api-url: 'test'};",
                "const config = {a:1", "const config = {a:1}; // end\nalert('x')", "a: 1\nold: false")) {
            for (List<String> pair : List.of(List.of(valid, yaml(code)), List.of(yaml(code), valid))) {
                MigrationPlan plan = new MigrationPlan(pair.getFirst(), pair.getLast(), CHECK);
                assertFalse(plan.needsMigration(true), code);
                assertEquals(pair.getLast(), plan.preview(Map.of(), true, CHECK).text());
            }
        }
    }

    /** Проверяет вложенный литерал, завершающую запятую, скобки и комментарии внутри строк, точность числа. */
    @Test
    void understandsNestedYamlAndEditsCopies() {
        String source = "app.yaml: |-\n  runtime: |-\n    module.exports = { url: 'https://test/};', n: 1.234567890123456789, };";
        MigrationPlan plan = MigrationPlan.editableCopy(source, CHECK);
        assertEquals(List.of("$[\"app.yaml\"].runtime.url", "$[\"app.yaml\"].runtime.n"),
                plan.changes().stream().map(Change::path).toList());
        assertEquals(source, plan.preview(Map.of(), true, CHECK).text());
        String result = plan.preview(Map.of(plan.changes().getFirst().path(), new Decision(CUSTOM, "'x'")), true, CHECK).text();
        assertTrue(result.contains("url: \"x\"") && result.contains("1.234567890123456789"), result);
    }

    /** Разница только в значениях, комментариях и отступах не меняет ни одного символа цели. */
    @Test
    void avoidsCosmeticRewrites() {
        String reference = yaml("window.cfg = { port: 80, flags: [] }");
        String target = yaml("/* QA */\nwindow.cfg = {port: 9000, /* local */ flags:[],};");
        MigrationPlan plan = new MigrationPlan(reference, target, CHECK);
        assertFalse(plan.needsMigration(true));
        assertEquals(target, plan.preview(Map.of(), true, CHECK).text());
    }

    /** Новое поле не уничтожает комментарии и цитирование общих параметров при перестановке. */
    @Test
    void keepsTargetCommentsAndNumberSpelling() {
        String reference = yaml("const cfg = {b:2, a:1, 'rate²':-0.0, count:1.0}; window.config = cfg");
        String target = yaml("const cfg = {\n  'a': /* units */ 11, // A\n  // B\n  b: 12 // end\n}; window.config = cfg");
        MigrationPlan plan = new MigrationPlan(reference, target, CHECK);
        String result = plan.preview(Map.of(CONFIG + ".rate²", new Decision(REFERENCE),
                CONFIG + ".count", new Decision(REFERENCE)), true, CHECK).text();
        String body = script(result);
        assertTrue(body.contains("'a': /* units */ 11, // A") && body.contains("// B\n  b: 12, // end"), body);
        assertTrue(body.contains("\"rate²\": -0.0") && body.contains("count: 1.0"), body);
        assertFalse(new MigrationPlan(reference, result, CHECK).needsMigration(true));
    }

    /** Перестановка отключается независимо от удаления лишних полей. Код за пределами данных неизменен. */
    @Test
    void removesObsoleteFieldsWithAndWithoutReordering() {
        String ref = yaml("window.config = {a:1, b:2}");
        String target = yaml("window.config = {b:22, old:0, a:11}");
        MigrationPlan plan = new MigrationPlan(ref, target, CHECK);
        assertTrue(plan.changes().isEmpty() && plan.needsMigration(false));
        for (boolean reorder : List.of(true, false)) {
            String result = script(plan.preview(Map.of(), reorder, CHECK).text());
            assertFalse(result.contains("old"));
            assertEquals(reorder, result.indexOf("a:11") < result.indexOf("b:22"));
        }
    }

    /** Недопустимые в объектном литерале значения нельзя случайно записать в целевой JS. */
    @Test
    void rejectsUnsafeCustomObjectOrNonFiniteNumber() {
        MigrationPlan plan = new MigrationPlan(yaml("window.app = {x: 1}"), yaml("window.app = {}"), CHECK);
        for (String invalid : List.of("{__proto__: {port: 99}}", ".inf", ".nan"))
            assertThrows(IllegalArgumentException.class,
                    () -> plan.preview(Map.of(CONFIG + ".x", new Decision(CUSTOM, invalid)), true, CHECK));
    }

    /** Отмена разбора большого объекта не должна трактоваться как обычный непрозрачный скрипт. */
    @Test
    void checksCancellationDuringParsing() {
        int[] calls = {0};
        String source = yaml("window.cfg = [" + "123,".repeat(5000) + "];");
        assertThrows(CancellationException.class, () -> MigrationPlan.editableCopy(source, () -> {
            if (++calls[0] == 250) throw new CancellationException();
        }));
    }
}
