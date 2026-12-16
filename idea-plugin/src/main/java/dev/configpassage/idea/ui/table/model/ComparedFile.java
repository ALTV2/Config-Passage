package dev.configpassage.idea.ui.table.model;

import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.environment.EnvironmentConfig;
import dev.configpassage.core.environment.EnvironmentFile;
import dev.configpassage.core.environment.EnvironmentFiles;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan;
import dev.configpassage.core.yaml.YamlDocument;
import dev.configpassage.idea.migration.ComparedPair;
import dev.configpassage.idea.migration.FileReview;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;

/**
 * Сравнение одного файла по всем выбранным контурам. Одинаковые ключи из разных файлов не объединяются.
 * @param path относительный путь от корня контура
 * @param review снимки документов и планы миграции, при ошибке чтения — null
 * @param targets черновики в порядке столбцов, включая сохранённые при временной ошибке чтения
 * @param parents пути ближайших родительских строк в эталоне
 * @param failure причина, по которой файл нельзя записать, или null после успешного сравнения
 */
public record ComparedFile(String path, FileReview review, List<TargetDecisions> targets, Map<String, String> parents,
                           RuntimeException failure) {
    /** {@return есть ли явный выбор или незавершённое редактирование новой копии в любом контуре} */
    public boolean hasDraft() {
        return targets.stream().anyMatch(TargetDecisions::hasDraft);
    }

    /** {@return полная причина остановки записи для строки состояния и подсказки} */
    public String error() {
        return failure == null ? "" : failure.getMessage();
    }

    /** Показывает координаты ошибки в её контуре. Прочие колонки не создают впечатления успешной проверки. */
    String diagnostic(String environment) {
        if (failure instanceof YamlDocument.LocatedProblem issue && environment.equals(issue.location))
            return "Строка " + issue.problem.line + ", столбец " + issue.problem.column;
        return "—";
    }

    /**
     * Сравнивает только файлы из эталона. Ошибка одного пути становится диагностической строкой,
     * чтобы пользователь мог увидеть остальные файлы и вернуться к ним после исправления.
     *
     * @param config корневые каталоги, исключения и текст заглушки
     * @param reference имя исходного контура
     * @param targets имена целей в порядке колонок
     * @param mode новые блоки целиком или отдельные ключи
     * @param check проверка отмены при обходе каталогов, разборе YAML и индексации строк
     * @return сравнения с изменениями или ошибками, включая файлы только с перестановками
     */
    public static List<ComparedFile> scan(EnvironmentConfig config, String reference, List<String> targets,
                                          AdditionMode mode, Runnable check) {
        List<ComparedFile> result = new ArrayList<>();
        for (EnvironmentFile file : EnvironmentFiles.scan(config, reference, targets, check)) {
            check.run();
            String path = file.relativePath();
            try {
                FileReview review = FileReview.read(config, path, reference, targets, mode, check);
                if (review.needsMigration(true)) result.add(create(review, check));
            } catch (CancellationException cancelled) {
                throw cancelled;
            } catch (IllegalArgumentException | IllegalStateException failure) {
                result.add(new ComparedFile(path, null, List.of(), Map.of(), failure));
            }
        }
        return List.copyOf(result);
    }

    /** Сохраняет черновики при временной ошибке чтения. После исправления сверяет обе версии буферов. */
    public static List<ComparedFile> restore(List<ComparedFile> files, List<ComparedFile> loaded) {
        Map<String, ComparedFile> previous = new HashMap<>();
        files.forEach(file -> previous.put(file.path(), file));
        return loaded.stream().map(file -> {
            ComparedFile old = previous.get(file.path());
            if (old == null || old.targets().isEmpty()) return file;
            if (file.review() == null) return new ComparedFile(file.path(), null, old.targets(), Map.of(), file.failure());
            // Порядок контуров фиксирован на всё время жизни диалога.
            for (int i = 0; i < file.targets().size(); i++) file.targets().get(i).restore(old.targets().get(i));
            return file;
        }).toList();
    }

    /** Готовит общие пути до чтения соседних значений. Содержимое корня доступно в diff и не нужно в индексе. */
    private static ComparedFile create(FileReview review, Runnable check) {
        Map<String, String> parents = indexParents(review, check);
        Set<String> fields = new HashSet<>(parents.keySet());
        fields.remove("$");
        List<TargetDecisions> targets = new ArrayList<>();
        review.pairs().forEach((name, pair) -> targets.add(new TargetDecisions(name, pair, fields, check)));
        return new ComparedFile(review.relativePath(), review, List.copyOf(targets), parents, null);
    }

    /** Обход в порядке эталона позволяет найти ближайшего добавленного предка без разбора пути по точкам. */
    private static Map<String, String> indexParents(FileReview review, Runnable check) {
        Map<int[], String> order = new TreeMap<>(Arrays::compare);
        for (ComparedPair pair : review.pairs().values()) {
            index(order, pair.plan(), check);
            if (pair.fields() != null) index(order, pair.fields(), check);
        }

        Map<String, String> parents = new LinkedHashMap<>();
        Deque<String> ancestors = new ArrayDeque<>();
        for (String key : order.values()) {
            check.run();
            while (!ancestors.isEmpty() && !childOf(key, ancestors.peek())) ancestors.pop();
            parents.put(key, ancestors.peek());
            ancestors.push(key);
        }

        return parents;
    }

    /** Запоминает только пути, по которым хотя бы один контур допускает выбор. */
    private static void index(Map<int[], String> order, MigrationPlan plan, Runnable check) {
        for (Change change : plan.changes()) {
            check.run();
            order.put(plan.referencePosition(change), change.referencePath());
        }
    }

    /** Учитывает границу сегмента, поэтому apiKey и ["api.port"] не считаются потомками api. */
    private static boolean childOf(String key, String parent) {
        return key.startsWith(parent + ".") || key.startsWith(parent + "[");
    }

    /** Объединяет один путь эталона во всех целях, сохраняя собственный индекс списка каждой цели. */
    List<ParameterRow> rows(boolean reorder) {
        if (review == null) return List.of(new ParameterRow(this, "Ошибка чтения", "", List.of(), true));
        Map<String, Map<TargetDecisions, Change>> grouped = changesByPath();
        Map<String, ParameterRow> indexed = new LinkedHashMap<>();
        Map<String, Change> retained = retainedEdits();
        for (String path : parents.keySet()) {
            Map<TargetDecisions, Change> changes = grouped.getOrDefault(path, Map.of());
            Change source = changes.isEmpty() ? retained.get(path) : changes.values().iterator().next();
            if (source == null) continue;
            List<DecisionCell> cells = cells(path, changes, indexed, source.removal());
            String reference = source.removal() ? "Отсутствует" : source.valueText();
            indexed.put(path, new ParameterRow(this, path, reference, cells, false));
        }
        List<ParameterRow> rows = new ArrayList<>(indexed.values());
        if (targets.stream().anyMatch(target -> !target.automatic(reorder).isEmpty())) {
            List<DecisionCell> cells = targets.stream()
                    .map(target -> new DecisionCell(target, null, null, target.automatic(reorder), null)).toList();
            rows.add(new ParameterRow(this, "Структура файла", "Автоматически", cells, true));
        }
        return rows;
    }

    /** Оставляет изменённую ячейку доступной для сброса, даже если сосед переключил новую копию на весь файл. */
    private Map<String, Change> retainedEdits() {
        Set<String> edited = new HashSet<>();
        targets.forEach(target -> edited.addAll(target.edits().keySet()));
        if (edited.isEmpty()) return Map.of();

        MigrationPlan copy = review.pairs().values().stream().map(ComparedPair::fields)
                .filter(Objects::nonNull).findFirst().orElse(null);
        if (copy == null) return Map.of();

        Map<String, Change> retained = new HashMap<>();
        for (Change field : copy.changes()) {
            if (edited.contains(field.referencePath())) retained.put(field.referencePath(), field);
        }
        return retained;
    }

    /** Группирует активные решения по эталонному пути после переключения режима новой копии. */
    private Map<String, Map<TargetDecisions, Change>> changesByPath() {
        Map<String, Map<TargetDecisions, Change>> grouped = new LinkedHashMap<>();
        for (TargetDecisions target : targets) {
            for (Change change : target.plan().changes())
                grouped.computeIfAbsent(change.referencePath(), key -> new LinkedHashMap<>()).put(target, change);
        }
        return grouped;
    }

    /** Связывает потомка с ближайшей целиком заменённой веткой. Соседние контуры остаются независимыми. */
    private List<DecisionCell> cells(String path, Map<TargetDecisions, Change> changes,
                                     Map<String, ParameterRow> rows, boolean removal) {
        String key = parents.get(path);
        while (key != null && !rows.containsKey(key)) key = parents.get(key);
        ParameterRow parent = rows.get(key);
        List<DecisionCell> cells = new ArrayList<>(targets.size());
        for (int i = 0; i < targets.size(); i++) {
            TargetDecisions target = targets.get(i);
            DecisionCell ancestor = parent == null ? null : parent.cells().get(i).governing();
            if (removal && !changes.containsKey(target))
                cells.add(new DecisionCell(target, null, null, "—", null));
            else if (ancestor != null && ancestor.coversChildren())
                cells.add(new DecisionCell(target, null, null, "", ancestor));
            else cells.add(new DecisionCell(target, changes.get(target), target.plan().existing(path),
                    target.unavailableReason(path), null));
        }
        return List.copyOf(cells);
    }
}
