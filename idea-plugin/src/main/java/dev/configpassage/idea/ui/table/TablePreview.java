package dev.configpassage.idea.ui.table;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.project.Project;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.ChangeDiff;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.migration.MigrationPlan;
import dev.configpassage.idea.ui.migration.PlanView;
import dev.configpassage.idea.ui.table.model.DecisionCell;
import dev.configpassage.idea.ui.table.model.ParameterRow;
import dev.configpassage.idea.ui.table.model.TargetDecisions;
import javax.swing.JComponent;

/**
 * Готовит сравнение по выбранной цели. Для долгих вычислений передаёт в фоновую задачу
 * снимок решений, поэтому быстрые переключения между контурами не смешивают черновики.
 */
final class TablePreview {
    private final PlanView diff;

    /** Привязывает редактор и отмену фоновых расчётов к сроку жизни диалога. */
    TablePreview(Project project, Disposable owner) {
        diff = new PlanView(project, owner, FileTypeManager.getInstance().getFileTypeByFileName("config.yaml"));
    }

    /** {@return единственный редактор сравнения для всех строк текущего окна} */
    JComponent editor() {
        return diff.editor();
    }

    /** При сворачивании освобождает редактор от старого результата и отменяет расчёт фрагмента. */
    void clear() {
        diff.message("");
    }

    /**
     * Для удаления и перестановки показывает весь файл, поскольку отдельного нового поля в такой строке нет.
     *
     * @param row выбранная строка общего файла
     * @param cell ячейка контура, определяющая план и набор решений
     * @param fragment запрос сравнения только выбранного параметра
     * @param reorder применять порядок эталона при расчёте результата
     */
    void show(ParameterRow row, DecisionCell cell, boolean fragment, boolean reorder) {
        String source = cell.target().name() + "  ·  " + row.file().path();
        if (fragment && !row.automatic()) showParameter(cell.governing(), source, reorder);
        else showFile(cell.target(), source, reorder);
    }

    /** Если у цели добавляется целый родитель, сравнивает его вместо недоступного для отдельной записи потомка. */
    private void showParameter(DecisionCell cell, String source, boolean reorder) {
        TargetDecisions target = cell.target();
        Decision decision = cell.decision();
        if (cell.existing() != null) {
            String title = decision == null ? "Без изменений" : "Будет записано";
            diff.showChange(check -> cell.existing().diff(decision, check), source, title);
            return;
        }
        Change change = cell.change();
        if (change == null) {
            diff.message("В контуре " + target.name() + " нет отдельного параметра. Для проверки откройте «Весь файл».");
            return;
        }

        MigrationPlan plan = target.plan();
        String before = target.plan().inheritsReference() ? target.name() + "  ·  Копия эталона" : source;
        String after = decision == null && !target.plan().inheritsReference() ? "Если взять из эталона" : "Будет записано";
        diff.showChange(check -> plan.previewChange(change.path(), decision, reorder, check), before, after);
    }

    /** Для пустого документа без решения показывает гипотетическую копию эталона и прямо указывает это в заголовке. */
    private void showFile(TargetDecisions target, String source, boolean reorder) {
        TargetDecisions.Draft draft = target.snapshot();
        String before = target.missingFile() ? "" : draft.pair().target().text();
        boolean incomplete = !target.plan().inheritsReference() && draft.decisions().size() < target.plan().changes().size();
        if (incomplete && target.plan().changes().getFirst().referencePath().equals("$")) {
            diff.showChange(check -> new ChangeDiff(before, draft.pair().reference().text()), source, "Если взять из эталона");
            return;
        }

        String title = target.missingFile() ? "Новый файл" : "Результат";
        diff.showChange(check -> new ChangeDiff(before, draft.preview(reorder, check).preview().text()),
                source, incomplete ? "Выбранные изменения" : title);
    }
}
