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
     */
    public record Draft(ComparedPair pair, boolean fields, Map<String, Decision> decisions) {
        /** Вычисляет результат именно для тех решений, которые были на экране при запуске задачи. */
        public ComparedPair.Result preview(boolean reorder, Runnable check) {
            return pair.preview(fields, decisions, reorder, check);
        }
    }

    private final String name;
    private final ComparedPair pair;
    private final Map<String, String> existing;
    private final Map<String, Decision> documentDecisions = new HashMap<>();
    private final Map<String, Decision> fieldOverrides = new HashMap<>();
    private final boolean expandable;
    private boolean byField;

    /** Дорогие проверки и поиск сохранённых значений выполняются один раз вне потока интерфейса. */
    TargetDecisions(String name, ComparedPair pair, Set<String> paths, Runnable check) {
        this.name = name;
        this.pair = pair;
        existing = pair.target() == null ? Map.of() : pair.plan().existingValues(paths, check);
        expandable = pair.fields() != null && pair.fields().changes().stream()
                .anyMatch(change -> !change.referencePath().equals("$"));
    }

    /** {@return имя столбца, по которому связываются решения и результаты пакетной записи} */
    public String name() { return name; }

    /** {@return отсутствовал ли файл при чтении, в отличие от существующего пустого документа} */
    public boolean missingFile() { return pair.target() == null; }

    /** {@return редактируются ли поля новой копии с наследованием эталонных значений} */
    public boolean byField() { return byField; }

    /** Меняет режим только для новой копии, сохраняя оба набора решений до закрытия окна. */
    public void toggleMode() {
        if (expandable) byField = !byField;
    }

    /** Описывает ячейку, если соседний контур требует решения, а эта цель такого параметра не добавляет. */
    String currentValue(String referencePath) {
        if (missingFile()) return byField ? "По полям" : "В новом файле";
        if (referencePath.equals("$")) return "Файл есть";
        return existing.getOrDefault(referencePath, "Другая структура");
    }

    /** Переносит решения при перечитывании, только если оба исходных документа остались теми же. */
    void restore(TargetDecisions old) {
        if (old == null || !same(pair.reference(), old.pair.reference()) || !same(pair.target(), old.pair.target())) return;
        byField = old.byField;
        documentDecisions.putAll(old.documentDecisions);
        fieldOverrides.putAll(old.fieldOverrides);
    }

    /** Сравнивает версии открытых буферов, в том числе отсутствие нового файла в обоих снимках. */
    private static boolean same(EditorSnapshot now, EditorSnapshot old) {
        return now == old || now != null && old != null && now.document() == old.document() && now.stamp() == old.stamp();
    }

    /** Учитывает ручные решения обоих режимов, включая временно скрытые поля новой копии. */
    boolean hasDraft() {
        return byField || !documentDecisions.isEmpty() || !fieldOverrides.isEmpty();
    }

    /** {@return активный способ заполнения цели с учётом поэлементного режима новой копии} */
    public MigrationPlan plan() {
        return byField ? pair.fields() : pair.plan();
    }

    /** Режимы не затирают решения друг друга при переключении. */
    Map<String, Decision> decisions() {
        return byField ? fieldOverrides : documentDecisions;
    }

    /** {@return снимок выбора для расчёта без доступа к изменяемым данным Swing} */
    public Draft snapshot() {
        return new Draft(pair, byField, Map.copyOf(decisions()));
    }

    /** {@return требуется ли отдельная строка для автоматических изменений структуры или создания пустого файла} */
    String automatic(boolean reorder) {
        if (pair.target() == null) return pair.plan().changes().isEmpty() ? "Создать файл" : "";
        if (pair.plan().hasAutomaticChanges(false)) return "Удаление";
        return reorder && pair.plan().hasAutomaticChanges(true) ? "Перестановка" : "";
    }

    /** {@return есть ли у нового файла поля, которые можно заполнить отдельно} */
    public boolean canExpand() {
        return expandable;
    }
}
