package dev.configpassage.idea.ui.table.model;

import dev.configpassage.core.environment.EnvironmentFile;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan;
import dev.configpassage.core.yaml.YamlDocument;
import dev.configpassage.idea.migration.ComparedPair;
import dev.configpassage.idea.migration.FileReview;
import dev.configpassage.idea.migration.MigrationSession;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.stream.Collectors;

/**
 * Сравнение одного файла по всем выбранным контурам. Одинаковые ключи из разных файлов не объединяются.
 * @param path относительный путь от корня контура
 * @param review снимки документов и планы миграции, при ошибке чтения — null
 * @param targets черновики в порядке столбцов, включая сохранённые при временной ошибке чтения
 * @param parameters общие строки всех режимов в порядке эталона
 * @param failure причина, по которой файл нельзя записать, или null после успешного сравнения
 */
public record ComparedFile(String path, FileReview review, List<TargetDecisions> targets, List<Change> parameters,
                           RuntimeException failure) {
    /** {@return есть ли явный выбор или незавершённое редактирование новой копии в любом контуре} */
    public boolean hasDraft() { return targets.stream().anyMatch(TargetDecisions::hasDraft); }

    /** {@return полная причина остановки записи для строки состояния и подсказки} */
    public String error() { return failure == null ? "" : failure.getMessage(); }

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
     * @param session направление сравнения и способ обработки новых веток
     * @param check проверка отмены при обходе каталогов, разборе YAML и индексации строк
     * @return сравнения с изменениями или ошибками, включая файлы только с перестановками
     */
    public static List<ComparedFile> scan(MigrationSession session, Runnable check) {
        List<ComparedFile> result = new ArrayList<>();
        for (EnvironmentFile file : session.files(check)) {
            check.run();
            String path = file.relativePath();
            try {
                FileReview review = new FileReview(session, path, check);
                if (review.needsMigration(true)) result.add(create(review, check));
            } catch (CancellationException cancelled) {
                throw cancelled;
            } catch (IllegalArgumentException | IllegalStateException failure) {
                result.add(new ComparedFile(path, null, List.of(), List.of(), failure));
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
            if (file.review() == null) return new ComparedFile(file.path(), null, old.targets(), List.of(), file.failure());
            // Порядок контуров фиксирован на всё время жизни диалога.
            for (int i = 0; i < file.targets().size(); i++) file.targets().get(i).restore(old.targets().get(i));
            return file;
        }).toList();
    }

    /** Готовит общие пути до чтения соседних значений. Содержимое корня доступно в diff и не нужно в индексе. */
    private static ComparedFile create(FileReview review, Runnable check) {
        Map<int[], Change> order = new TreeMap<>(Arrays::compare);
        for (ComparedPair pair : review.pairs().values()) {
            index(order, pair.plan(), check);
            if (pair.fields() != null) index(order, pair.fields(), check);
        }
        Set<String> fields = order.values().stream().filter(change -> !change.removal())
                .map(Change::referencePath).filter(path -> !path.equals("$")).collect(Collectors.toSet());
        List<TargetDecisions> targets = new ArrayList<>();
        review.pairs().forEach((name, pair) -> targets.add(new TargetDecisions(name, pair, fields, check)));
        return new ComparedFile(review.relativePath(), review, List.copyOf(targets), List.copyOf(order.values()), null);
    }

    /** Для общей строки достаточно одного эталонного значения. Индексы цели остаются у каждого контура свои. */
    private static void index(Map<int[], Change> order, MigrationPlan plan, Runnable check) {
        for (Change change : plan.changes()) {
            check.run();
            order.putIfAbsent(plan.referencePosition(change), change);
        }
    }

    /** Учитывает границу сегмента, поэтому apiKey и ["api.port"] не считаются потомками api. */
    private static boolean childOf(String key, String parent) {
        return key.startsWith(parent + ".") || key.startsWith(parent + "[");
    }

    /**
     * Строит строки от родителей к потомкам. В стеке остаются только видимые предки текущего
     * параметра, поэтому переключение новой копии не оставляет ссылок на скрытую строку.
     */
    List<ParameterRow> rows(boolean reorder) {
        if (review == null) return List.of(new ParameterRow(this, "Ошибка чтения", "", List.of(), true));
        List<ParameterRow> rows = new ArrayList<>();
        Deque<ParameterRow> parents = new ArrayDeque<>();
        for (Change field : parameters) {
            String key = field.referencePath();
            if (targets.stream().noneMatch(target -> target.shows(key))) continue;
            while (!parents.isEmpty() && !childOf(key, parents.peek().key())) parents.pop();
            String value = field.removal() ? "Отсутствует" : field.valueText();
            ParameterRow row = new ParameterRow(this, key, value, cells(field, parents.peek()), false);
            rows.add(row);
            parents.push(row);
        }
        addAutomatic(rows, reorder);
        return rows;
    }

    /** Автоматические изменения объединены в одну строку на файл. Её нет, если все цели без изменений. */
    private void addAutomatic(List<ParameterRow> rows, boolean reorder) {
        if (targets.stream().noneMatch(target -> !target.automatic(reorder).isEmpty())) return;
        List<DecisionCell> cells = targets.stream()
                .map(target -> new DecisionCell(target, null, null, target.automatic(reorder), null)).toList();
        rows.add(new ParameterRow(this, "Структура файла", "Автоматически", cells, true));
    }

    /** Ссылка на родительское решение действует только внутри своего столбца. */
    private List<DecisionCell> cells(Change field, ParameterRow parent) {
        List<DecisionCell> cells = new ArrayList<>(targets.size());
        for (int i = 0; i < targets.size(); i++) {
            DecisionCell ancestor = parent == null ? null : parent.cells().get(i).governing();
            cells.add(targets.get(i).cell(field, ancestor));
        }
        return List.copyOf(cells);
    }
}
