package dev.configpassage.idea.ui.table.model;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.idea.migration.ComparedPair.Draft;
import dev.configpassage.idea.migration.FileReview;
import dev.configpassage.idea.migration.PreparedBatch;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import javax.swing.table.AbstractTableModel;

/** Фильтр изменяет только видимые строки. Состав общей записи от поиска не зависит. */
public final class MigrationTableModel extends AbstractTableModel {
    public static final int FIRST_TARGET = 3;
    private final String reference;
    private final List<String> headers = new ArrayList<>();
    private final BiConsumer<DecisionCell, Decision> edited;
    private final Map<String, Integer> pendingByTarget = new HashMap<>();
    private List<ParameterRow> visible = List.of();
    private List<ParameterRow> all = List.of();
    private List<ComparedFile> active = List.of();
    private int total, remaining, automatic;
    private ComparedFile firstError;

    /** Показатели по всему набору файлов, независимо от строки поиска и переключателя нерешённых. */
    public record Progress(int files, int total, int remaining, int automatic) {}

    /** {@return текущее состояние для нижней панели и проверки готовности к записи} */
    public Progress progress() { return new Progress(active.size(), total, remaining, automatic); }

    /** {@return первая ошибка чтения среди всех файлов или null, если доступны все контуры} */
    public ComparedFile firstError() { return firstError; }

    /** {@return отсутствуют ли изменения, включая временно скрытые фильтрами} */
    public boolean isEmpty() { return active.isEmpty(); }

    /** Фиксирует решения всех контуров на EDT. Возвращённая задача читает только этот снимок. */
    public Function<Runnable, PreparedBatch> snapshot(boolean reorder) {
        Map<FileReview, Map<String, Draft>> batch = new LinkedHashMap<>();
        for (ComparedFile file : active) {
            Map<String, Draft> targets = new LinkedHashMap<>();
            for (TargetDecisions target : file.targets()) targets.put(target.name(), target.snapshot());
            batch.put(file.review(), targets);
        }
        return check -> PreparedBatch.prepare(batch, reorder, check);
    }

    /** Закрепляет порядок столбцов в соответствии с выбором контуров при старте миграции. */
    public MigrationTableModel(String reference, List<String> targets, BiConsumer<DecisionCell, Decision> edited) {
        this.reference = reference;
        this.edited = edited;
        headers.addAll(List.of("Файл", "Ключ", "Эталон · " + reference));
        headers.addAll(targets);
    }

    /** Перестраивает группы только при смене состава полей, порядка или набора документов. */
    public void rebuild(List<ComparedFile> files, boolean reorder) {
        List<ComparedFile> included = new ArrayList<>();
        List<ParameterRow> rows = new ArrayList<>();
        pendingByTarget.clear();
        total = remaining = automatic = 0;
        firstError = null;
        for (ComparedFile file : files) {
            List<ParameterRow> group = file.rows(reorder);
            if (group.isEmpty()) continue;
            included.add(file);
            rows.addAll(group);
            if (file.review() == null && firstError == null) firstError = file;
            for (ParameterRow row : group) count(row);
        }
        active = List.copyOf(included);
        all = rows;
    }

    /** Поля готовой копии считаются заполненными по умолчанию. Служебные строки не входят в число решений. */
    private void count(ParameterRow row) {
        if (row.automatic() && row.file().review() != null) automatic++;
        for (DecisionCell cell : row.cells()) {
            if (cell.change() != null && !cell.target().plan().inheritsReference()) total++;
            if (cell.pending()) changePending(cell, 1);
        }
    }

    /** Изменяет общий счётчик и счётчик нужного контура одной операцией. */
    private void changePending(DecisionCell cell, int delta) {
        remaining += delta;
        pendingByTarget.merge(cell.target().name(), delta, Integer::sum);
    }

    /** Возвращает число незаполненных ячеек во всех файлах контура, включая скрытые поиском. */
    public int pending(int column) {
        return column < FIRST_TARGET ? 0 : pendingByTarget.getOrDefault(headers.get(column), 0);
    }

    /** Синхронно меняет счётчики строки состояния и заголовка, не сканируя заново все файлы. */
    public void choose(DecisionCell cell, Decision decision) {
        int before = cell.pending() ? 1 : 0;
        cell.choose(decision);
        int delta = (cell.pending() ? 1 : 0) - before;
        if (delta != 0) changePending(cell, delta);
    }

    /** Оставляет на экране ошибочные файлы даже при фильтрации нерешённых параметров. */
    public void filter(String search, boolean pending) {
        String query = search.strip().toLowerCase(Locale.ROOT);
        visible = all.stream().filter(row -> row.matches(query))
                .filter(row -> !pending || row.file().review() == null || row.pending() > 0).toList();
        fireTableDataChanged();
    }

    /** {@return строка таблицы после применения обоих фильтров} */
    public ParameterRow row(int index) {
        return index < 0 || index >= visible.size() ? null : visible.get(index);
    }

    /** Находит прежнюю строку при редактировании или возвращает ближайшую после её скрытия. */
    public int restore(ParameterRow previous, int fallback) {
        for (int i = 0; i < visible.size(); i++) {
            ParameterRow row = visible.get(i);
            if (row.sameParameter(previous)) return i;
        }
        return Math.min(Math.max(0, fallback), visible.size() - 1);
    }

    /** У заголовочных столбцов и строки диагностики нет собственной редактируемой ячейки. */
    public DecisionCell cell(int index, int column) {
        ParameterRow row = row(index);
        return column < FIRST_TARGET || row == null || row.cells().isEmpty() ? null : row.cells().get(column - FIRST_TARGET);
    }

    /** {@return число видимых строк} */
    @Override public int getRowCount() { return visible.size(); }

    /** {@return три постоянных столбца и по одному на каждую цель} */
    @Override public int getColumnCount() { return headers.size(); }

    /** {@return подпись колонки с именем окружения без сокращений} */
    @Override public String getColumnName(int column) { return headers.get(column); }

    /** Возвращает исходный текст для копирования. Сокращения используются только при рисовании. */
    @Override public String getValueAt(int index, int column) {
        ParameterRow row = visible.get(index);
        if (column >= 2 && row.file().review() == null)
            return row.file().diagnostic(column == 2 ? reference : headers.get(column));
        return switch (column) {
            case 0 -> row.file().path();
            case 1 -> row.label();
            case 2 -> row.reference();
            default -> cell(index, column).value();
        };
    }

    /** Многострочные блоки редактируются в штатном редакторе плагина. */
    @Override public boolean isCellEditable(int index, int column) {
        DecisionCell cell = cell(index, column);
        return cell != null && cell.inline();
    }

    /** Принимает только подтверждённое ручное значение для доступной цели. */
    @Override public void setValueAt(Object value, int index, int column) {
        if (isCellEditable(index, column)) edited.accept(cell(index, column), new Decision(Choice.CUSTOM, value.toString()));
    }
}
