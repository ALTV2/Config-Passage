package dev.configpassage.idea.ui.table.model;

import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.migration.MigrationPlan;
import dev.configpassage.idea.migration.ComparedPair;
import dev.configpassage.idea.migration.EditorSnapshot;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Решения по одному файлу одного контура. Пути решений относятся к цели, строки таблицы — к эталону. */
public final class TargetDecisions {
    /**
     * Снимок для фоновой проверки. После передачи в фоновый поток новые решения остаются в интерфейсе.
     * @param pair исходные документы и рассчитанные планы
     * @param fields признак редактирования по полям
     * @param decisions копия решений активного режима
     * @param tablePlan план с индексом доступных значений этой цели
     * @param edits подтверждённые правки существующих ячеек по адресам эталона
     */
    public record Draft(ComparedPair pair, boolean fields, Map<String, Decision> decisions,
                        MigrationPlan tablePlan, Map<String, Decision> edits) {
        /** Вычисляет результат именно для тех решений, которые были на экране при запуске задачи. */
        public ComparedPair.Result preview(boolean reorder, Runnable check) {
            if (edits.isEmpty()) return pair.preview(fields, decisions, reorder, check);
            return pair.checkedResult(tablePlan.preview(decisions, edits, reorder, check));
        }
    }

    private final String name;
    private final ComparedPair pair;
    private final MigrationPlan tablePlan;
    private final Map<String, Decision> edits = new HashMap<>();
    private final Map<String, Decision> documentDecisions = new HashMap<>();
    private final Map<String, Decision> fieldOverrides = new HashMap<>();
    private final boolean expandable;
    private final boolean initiallyByField;
    private boolean byField;

    /** Дорогие проверки и поиск сохранённых значений выполняются один раз вне потока интерфейса. */
    TargetDecisions(String name, ComparedPair pair, Set<String> paths, Runnable check) {
        this.name = name;
        this.pair = pair;
        tablePlan = pair.plan().forTable(paths, check);
        expandable = pair.fields() != null && pair.fields().changes().stream()
                .anyMatch(change -> !change.referencePath().equals("$"));
        initiallyByField = expandable && !pair.fields().inheritsReference();
        byField = initiallyByField;
    }

    /** {@return имя столбца, по которому связываются решения и результаты пакетной записи} */
    public String name() { return name; }

    /** {@return отсутствовал ли файл при чтении, в отличие от существующего пустого документа} */
    public boolean missingFile() { return pair.target() == null; }

    /** {@return показаны ли отдельные поля отсутствующего файла вместо строки создания целиком} */
    public boolean byField() { return byField; }

    /** Меняет режим только для новой копии, сохраняя оба набора решений до закрытия окна. */
    public void toggleMode() {
        if (expandable) byField = !byField;
    }

    /** Описывает ячейку, если соседний контур требует решения, а эта цель такого параметра не добавляет. */
    String unavailableReason(String referencePath) {
        if (missingFile()) return byField ? "По полям" : "В новом файле";
        if (referencePath.equals("$")) return "Файл есть";
        return "Другая структура";
    }

    /** Переносит решения при перечитывании, только если оба исходных документа остались теми же. */
    void restore(TargetDecisions old) {
        if (old == null || !same(pair.reference(), old.pair.reference()) || !same(pair.target(), old.pair.target())) return;
        byField = old.byField;
        documentDecisions.putAll(old.documentDecisions);
        fieldOverrides.putAll(old.fieldOverrides);
        old.edits.forEach((path, value) -> {
            if (tablePlan.existing(path) != null) edits.put(path, value);
        });
    }

    /** Сравнивает версии открытых буферов, в том числе отсутствие нового файла в обоих снимках. */
    private static boolean same(EditorSnapshot now, EditorSnapshot old) {
        return now == old || now != null && old != null && now.document() == old.document() && now.stamp() == old.stamp();
    }

    /** Учитывает ручные решения обоих режимов, включая временно скрытые поля новой копии. */
    boolean hasDraft() {
        return byField != initiallyByField || !documentDecisions.isEmpty() || !fieldOverrides.isEmpty() || !edits.isEmpty();
    }

    /** {@return активный способ заполнения цели с учётом поэлементного режима новой копии} */
    public MigrationPlan plan() {
        return byField ? pair.fields() : tablePlan;
    }

    /** Отдельное хранение защищает уже заданные значения от массового выбора для новых полей. */
    Map<String, Decision> edits() { return edits; }

    /** Режимы не затирают решения друг друга при переключении. */
    Map<String, Decision> decisions() {
        return byField ? fieldOverrides : documentDecisions;
    }

    /** {@return снимок выбора для расчёта без доступа к изменяемым данным Swing} */
    public Draft snapshot() {
        return new Draft(pair, byField, Map.copyOf(decisions()), tablePlan, Map.copyOf(edits));
    }

    /** {@return требуется ли отдельная строка для автоматических изменений структуры или создания пустого файла} */
    String automatic(boolean reorder) {
        if (pair.target() == null) return pair.plan().changes().isEmpty() ? "Создать файл" : "";
        if (pair.plan().hasAutomaticChanges(false)) return "Удаление";
        return reorder && pair.plan().hasAutomaticChanges(true) ? "Порядок и отступы" : "";
    }

    /** {@return есть ли у нового файла поля, которые можно заполнить отдельно} */
    public boolean canExpand() {
        return expandable;
    }
}
