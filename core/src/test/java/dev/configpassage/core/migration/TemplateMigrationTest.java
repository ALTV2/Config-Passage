package dev.configpassage.core.migration;

import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.yaml.YamlDocument;
import dev.configpassage.core.yaml.YamlKeys;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

import static dev.configpassage.core.enums.Choice.CUSTOM;
import static dev.configpassage.core.enums.Choice.REFERENCE;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет фактический текст, который виден в таблице и записывается в целевой YAML без вычисления шаблонов. */
class TemplateMigrationTest {
    private static final Runnable CHECK = () -> {};

    /** Принимает все добавления из эталона и проверяет, что в плане нет оставшихся решений. */
    private static String accept(MigrationPlan plan) {
        Map<String, Decision> decisions = plan.changes().stream()
                .collect(Collectors.toMap(Change::path, change -> new Decision(REFERENCE)));
        MigrationPlan.Preview result = plan.preview(decisions, true, CHECK);
        assertEquals(0, result.unresolved());
        return result.text();
    }

    /** Внешние кавычки, пробелы, соседние выражения и символы YAML внутри фильтра сохраняются дословно. */
    @Test
    void preservesSpellingAndLocalTemplate() {
        String reference = """
                local: {{ .dev }}
                user: {{ .sdfds }}
                url: https://{{ .domain }}/{{ .path }}{{ .query }}
                text: '{{-  .name | default "a: #, []"  -}}'
                other: "{{ .quoted }}"
                args: [{{ .count }}, {{ .rate | default 42 }}]
                """;
        MigrationPlan plan = new MigrationPlan(reference, "local: {{ .prod }} # {{ keep }}\n", CHECK);
        assertEquals("{{ .sdfds }}", plan.changes().getFirst().reference());
        String result = accept(plan);
        assertTrue(result.contains("local: {{ .prod }} # {{ keep }}"), result);
        reference.lines().skip(1).forEach(line -> assertTrue(result.contains(line), result));
    }

    /** Вложенность не мешает разобрать новый параметр, показать его путь и принять именно его. */
    @Test
    void discoversNestedTemplates() {
        String target = "config: |\n  app.yaml: |-\n    port: 9090\n";
        String template = "{{ .cfg | default \"}}\" }}";
        MigrationPlan plan = new MigrationPlan(target.replace("9090", "80") + "    user: " + template + "\n", target, CHECK);
        assertEquals(List.of("$.config[\"app.yaml\"].user"), plan.changes().stream().map(Change::referencePath).toList());
        assertEquals(target + "    user: " + template + "\n", accept(plan));
    }

    /** Введённое вручную выражение и символы за пределами BMP не сдвигают последующие узлы или комментарии. */
    @Test
    void acceptsCustomTextWithoutOffsetDrift() {
        String target = "title: {{ .имя | default \"🚀\" }}\n# {{ note }}\nend: true\n# footer\n";
        MigrationPlan plan = new MigrationPlan("title: name\npath: here\nend: false\n", target, CHECK);
        String template = "{{ .path | default \"$1\\folder\" }}";
        String result = plan.preview(Map.of("$.path", new Decision(CUSTOM, template)), true, CHECK).text();
        assertTrue(result.contains("path: " + template), result);
        assertTrue(result.contains("# {{ note }}\nend: true\n# footer"), result);
        assertEquals(template, YamlKeys.entries(YamlDocument.parse(result, CHECK).root).get("path").value().value);
    }

    /** Подстановка из комментария к заголовку литерала не должна оказаться в содержимом самого блока. */
    @Test
    void separatesHeaderCommentFromLiteral() {
        String yaml = "file: | # {{ comment }}\n  key: {{ .sdfds }}\n";
        YamlDocument.Node root = YamlDocument.parse(yaml, CHECK).root;
        assertEquals("key: {{ .sdfds }}\n", YamlKeys.entries(root).get("file").value().value);
    }

    /** Даже тысячи соседних коротких маркеров не сдвигают последний ключ или комментарий за ним. */
    @Test
    void keepsOffsetsAfterManyExpressions() {
        String expressions = "{{}}".repeat(1500);
        String target = "ids: " + expressions + "\n# footer\n";
        String result = accept(new MigrationPlan("ids: x\nnext: {{ .next }}\n", target, CHECK));
        assertTrue(result.contains("ids: " + expressions));
        assertTrue(result.endsWith("next: {{ .next }}\n# footer\n"));
    }

    /** Шаблоны не отключают штатную проверку структуры, повторных ключей и незавершённых выражений. */
    @Test
    void rejectsMalformedDocuments() {
        for (String invalid : List.of("x: {{ .ok }}\ny: [\n", "x: {{ .ok }}\nx: 1", "x: {{ .unfinished\ny: 1"))
            assertThrows(YamlDocument.Problem.class, () -> YamlDocument.parse(invalid, CHECK), invalid);
    }
}
