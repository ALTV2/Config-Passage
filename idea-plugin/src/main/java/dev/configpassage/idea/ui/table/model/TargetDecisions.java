package dev.configpassage.idea.ui.table.model;

import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.migration.MigrationPlan;
import dev.configpassage.idea.migration.ComparedPair.Draft;
import dev.configpassage.idea.migration.ComparedPair;
import dev.configpassage.idea.migration.EditorSnapshot;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Решения по одному файлу одного контура. Пути решений относятся к цели, строки таблицы — к эталону. */
public final class TargetDecisions {
    /** Один режим заполнения. По пути эталона ищем строку, а решение записываем по пути цели. */
    private static final class Mode {
        final MigrationPlan plan;
        final Map<String, Change> changes = new HashMap<>();
        final Map<String, Decision> decisions = new HashMap<>();

        /** Индекс строится до показа окна и не меняется при поиске или переключении режима. */
        Mode(MigrationPlan plan) {
            this.plan = plan;
            for (Change change : plan.changes()) changes.put(change.referencePath(), change);
        }
    }

    private final String name;
    private final ComparedPair pair;
    private final Map<String, Decision> edits = new HashMap<>();
    private final Mode document, fields, initial;
    private Mode active;

    /** Дорогие проверки и поиск сохранённых значений выполняются один раз вне потока интерфейса. */
    TargetDecisions(String name, ComparedPair pair, Set<String> paths, Runnable check) {
        this.name = name;
        this.pair = pair;
        document = new Mode(pair.plan().forTable(paths, check));
        fields = pair.canExpand() ? new Mode(pair.fields()) : null;
        initial = fields != null && !fields.plan.inheritsReference() ? fields : document;
        active = initial;
    }

    /** {@return имя столбца, по которому связываются решения и результаты пакетной записи} */
    public String name() { return name; }

    /** {@return отсутствовал ли файл при чтении, в отличие от существующего пустого документа} */
    public boolean missingFile() { return pair.target() == null; }

    /** {@return показаны ли отдельные поля отсутствующего файла вместо строки создания целиком} */
    public boolean byField() { return active == fields; }

    /** Меняет режим только для новой копии, сохраняя оба набора решений до закрытия окна. */
    public void toggleMode() {
        if (canExpand()) active = byField() ? document : fields;
    }

    /** Оставляет подтверждённую правку доступной для сброса, даже если сосед переключился на весь файл. */
    boolean shows(String path) { return active.changes.containsKey(path) || edits.containsKey(path); }

    /** Удаления относятся только к своему списку. Выбор родителя временно закрывает решения его потомков. */
    DecisionCell cell(Change field, DecisionCell ancestor) {
        String path = field.referencePath();
        Change change = active.changes.get(path);
        if (field.removal() && change == null) return new DecisionCell(this, null, null, "—", null);
        if (ancestor != null && ancestor.coversChildren()) return new DecisionCell(this, null, null, "", ancestor);
        return new DecisionCell(this, change, plan().existing(path), unavailableReason(path), null);
    }

    /** Описывает ячейку, если соседний контур требует решения, а эта цель такого параметра не добавляет. */
    private String unavailableReason(String referencePath) {
        if (missingFile()) return byField() ? "По полям" : "В новом файле";
        if (referencePath.equals("$")) return "Файл есть";
        return "Другая структура";
    }

    /** Переносит решения при перечитывании, только если оба исходных документа остались теми же. */
    void restore(TargetDecisions old) {
        if (old == null || !same(pair.reference(), old.pair.reference()) || !same(pair.target(), old.pair.target())) return;
        document.decisions.putAll(old.document.decisions);
        if (fields != null && old.fields != null) {
            fields.decisions.putAll(old.fields.decisions);
            active = old.byField() ? fields : document;
        }
        old.edits.forEach((path, value) -> {
            if (document.plan.existing(path) != null) edits.put(path, value);
        });
    }

    /** Сравнивает версии открытых буферов, в том числе отсутствие нового файла в обоих снимках. */
    private static boolean same(EditorSnapshot now, EditorSnapshot old) {
        return now == old || now != null && old != null && now.document() == old.document() && now.stamp() == old.stamp();
    }

    /** Учитывает ручные решения обоих режимов, включая временно скрытые поля новой копии. */
    boolean hasDraft() {
        return active != initial || !edits.isEmpty() || !document.decisions.isEmpty()
                || fields != null && !fields.decisions.isEmpty();
    }

    /** {@return активный способ заполнения цели с учётом поэлементного режима новой копии} */
    public MigrationPlan plan() { return active.plan; }

    /** Отдельное хранение защищает уже заданные значения от массового выбора для новых полей. */
    Map<String, Decision> edits() { return edits; }

    /** Режимы не затирают решения друг друга при переключении. */
    Map<String, Decision> decisions() { return active.decisions; }

    /** {@return снимок выбора для расчёта без доступа к изменяемым данным Swing} */
    public Draft snapshot() { return new Draft(pair, plan(), decisions(), edits); }

    /** {@return требуется ли отдельная строка для автоматических изменений структуры или создания пустого файла} */
    String automatic(boolean reorder) {
        if (pair.target() == null) return pair.plan().changes().isEmpty() ? "Создать файл" : "";
        if (pair.plan().hasAutomaticChanges(false)) return "Удаление";
        return reorder && pair.plan().hasAutomaticChanges(true) ? "Порядок и отступы" : "";
    }

    /** {@return есть ли у нового файла поля, которые можно заполнить отдельно} */
    public boolean canExpand() { return fields != null; }
}
