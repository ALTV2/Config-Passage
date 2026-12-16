package dev.configpassage.idea.ui.table;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.environment.EnvironmentConfig;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.idea.migration.MigrationSession;
import dev.configpassage.idea.migration.PreparedBatch;
import dev.configpassage.idea.settings.EnvironmentSettings;
import dev.configpassage.idea.ui.decisions.ValueDialog;
import dev.configpassage.idea.ui.migration.ApplyChangesDialog;
import dev.configpassage.idea.ui.support.DialogControls;
import dev.configpassage.idea.ui.support.LatestTask;
import dev.configpassage.idea.ui.table.grid.CellMenu;
import dev.configpassage.idea.ui.table.grid.DecisionTable;
import dev.configpassage.idea.ui.table.model.ComparedFile;
import dev.configpassage.idea.ui.table.model.DecisionCell;
import dev.configpassage.idea.ui.table.model.MigrationTableModel;
import java.util.List;
import java.util.Objects;
import javax.swing.JComponent;

/** Показывает все файлы и контуры в таблице. До общей команды записи решения хранятся в черновиках. */
public final class TableMigrationDialog extends DialogWrapper {
    private final Project project;
    private final MigrationSession session;
    private final LatestTask loader;
    private final MigrationTableModel model;
    private final DecisionTable table;
    private final MigrationTablePanel view;
    private List<ComparedFile> files = List.of();
    private PreparedBatch ready;

    /**
     * Создаёт таблицу для одного направления переноса. Снимки файлов читает после открытия окна,
     * чтобы фоновое чтение учитывало модальность диалога IDEA.
     *
     * @param project проект для редакторов, команды записи и общей отмены
     * @param config проверенные корни контуров, исключения и текст заглушки
     * @param reference имя исходного контура
     * @param targets имена целевых контуров в порядке столбцов
     */
    public TableMigrationDialog(Project project, EnvironmentConfig config, String reference, List<String> targets) {
        super(project);
        this.project = project;
        boolean split = project.getService(EnvironmentSettings.class).splitNewKeys();
        session = new MigrationSession(config, reference, targets, split ? AdditionMode.KEYS : AdditionMode.BLOCKS);
        loader = new LatestTask(project, getDisposable());
        model = new MigrationTableModel(reference, targets, this::choose);
        CellMenu menu = new CellMenu(this::decide, this::reset, this::switchFields, this::goToParent);
        table = new DecisionTable(model, this::selection, menu, this::invalid);
        view = new MigrationTablePanel(project, getDisposable(), table);
        setTitle("Config Propagation · таблица");
        setOKButtonText("Применить изменения");
        setCancelButtonText("Закрыть");
        init();
        view.sizeButton.preferTitleBar(this);
        bindActions();
        busy(true);
    }

    /** Переключение фильтров не перечитывает диск и не затрагивает решения по скрытым файлам. */
    private void bindActions() {
        view.reorder.addActionListener(event -> rebuild());
        view.reload.addActionListener(event -> scan());
        table.addPropertyChangeListener("tableCellEditor", event -> {
            if (table.isEditing()) setOKActionEnabled(false);
            else if (table.isEnabled() && !view.reload.isVisible()) updateStatus();
        });
        DialogControls.onOpen(getWindow(), this::scan);
    }

    /** {@return таблица, инструменты выбора и встроенный diff} */
    @Override protected JComponent createCenterPanel() { return view; }

    /** Размеры таблицы и классического окна хранятся независимо. */
    @Override protected String getDimensionServiceKey() { return "ConfigPropagation.Table"; }

    /** После открытия клавиши управления таблицей доступны без лишнего щелчка. */
    @Override public JComponent getPreferredFocusedComponent() { return table; }

    /** Блокирует действия до получения согласованного снимка всех сервисов. */
    private void busy(boolean value) {
        view.setLoading(value);
        if (value) {
            setOKActionEnabled(false);
            ready = null;
        }
    }

    /** При повторном чтении переносит только решения для неизменившихся пар документов. */
    private void scan() {
        busy(true);
        loader.start(check -> ComparedFile.scan(session, check), loaded -> {
            files = ComparedFile.restore(files, loaded);
            busy(false);
            rebuild();
            table.requestFocusInWindow();
        }, failure -> {
            // До успешного перечитывания сохраняем предыдущие черновики, но исключаем их из записи.
            busy(false);
            model.rebuild(List.of(), false);
            view.showScanError();
            failed(failure);
        });
    }

    /** При создании нового файла можно заполнить его целиком или переопределить значения отдельных полей. */
    private void switchFields() {
        DecisionCell cell = table.cell();
        if (cell == null || !cell.target().canExpand()) return;
        cell.target().toggleMode();
        view.pending.setSelected(false);
        rebuild();
        view.selectTarget(cell);
    }

    /** Оставляет на экране только применимые файлы, не теряя черновики при изменении порядка. */
    private void rebuild() {
        model.rebuild(files, view.reorder.isSelected());
        refresh(false);
    }

    /** Обновляет подсказку и открытое сравнение, когда загружены все строки. */
    private void selection() {
        if (table.isEnabled()) view.selection();
    }

    /** Переход к родителю меняет только фильтр и фокус, оставляя решения нетронутыми. */
    private void goToParent() { view.goToParent(); }

    /** Запрашивает ручной ввод один раз. Общая команда пропускает уже заполненные и существующие ячейки. */
    private void decide(Choice choice, boolean shared) {
        DecisionCell cell = table.cell();
        if (!table.isEnabled() || cell == null) return;
        if (cell.existing() != null && !shared && choice == Choice.CUSTOM
                && table.getSelectedColumn() >= MigrationTableModel.FIRST_TARGET) {
            ExistingValueDialog.edit(project, table.row(), cell).ifPresent(value -> choose(cell, value));
            return;
        }
        if (cell.change() == null || shared && table.row().pending() == 0) return;

        ValueDialog.choose(project, cell.change(), choice, cell.decision(), shared)
                .ifPresent(value -> applyChoice(cell, value, shared));
    }

    /** Обновляет таблицу только после заполнения всех подходящих ячеек выбранной строки. */
    private void applyChoice(DecisionCell cell, Decision value, boolean shared) {
        if (!shared) {
            choose(cell, value);
            return;
        }
        for (DecisionCell target : table.row().cells()) {
            if (target.pending()) model.choose(target, value);
        }
        refresh(true);
    }

    /** Отменяет выбор только в активной ячейке. */
    private void reset() {
        DecisionCell cell = table.cell();
        if (cell != null && cell.decision() != null) choose(cell, null);
    }

    /** Ввод из редактора ячейки проходит тот же путь, что и решение из меню. */
    private void choose(DecisionCell cell, Decision decision) {
        model.choose(cell, decision);
        if (cell.existing() == null) refresh(decision != null);
        else rebuild();
    }

    /** Сразу убирает решённые строки. После последнего выбора открывает всю таблицу для проверки. */
    private void refresh(boolean advance) {
        loader.cancel();
        ready = null;
        setOKActionEnabled(false);
        view.refreshFilters(advance);
        updateStatus();
        if (model.isEmpty() || model.firstError() != null) return;

        loader.start(model.snapshot(view.reorder.isSelected()), batch -> {
            ready = batch;
            updateStatus();
        }, this::failed);
    }

    /** Показывает общий прогресс, включая скрытые строки и автоматические изменения. */
    private void updateStatus() {
        setOKActionEnabled(false);
        ComparedFile error = model.firstError();
        if (error != null) {
            invalid(error.path() + " · " + error.error());
            view.reload.setVisible(true);
            return;
        }
        if (model.isEmpty()) {
            view.message("Все контуры актуальны", false);
            return;
        }
        MigrationTableModel.Progress progress = model.progress();
        boolean canWrite = ready != null && ready.hasChanges();
        if (progress.remaining() > 0 || canWrite) view.summary(progress);
        else if (ready == null) view.message("Проверка перед записью…", true);
        else view.message("Нет изменений для записи", false);
        setOKActionEnabled(canWrite && !table.isEditing());
    }

    /** Сообщает ошибку, сохраняя введённые решения для исправления на месте. */
    private void invalid(String reason) {
        view.message(reason, false);
        setOKActionEnabled(false);
    }

    /** После внешних изменений можно обновить снимки без повторного запуска всего диалога. */
    private void failed(Throwable failure) {
        ready = null;
        invalid(Objects.toString(failure.getMessage(), "Не удалось подготовить миграцию"));
        view.reload.setVisible(true);
    }

    /** Случайное закрытие окна не должно уничтожать решения по нескольким сервисам. */
    @Override public void doCancelAction() {
        if (table.isEditing()) {
            table.getCellEditor().cancelCellEditing();
            return;
        }
        boolean dirty = (ready == null || ready.hasChanges()) && files.stream().anyMatch(ComparedFile::hasDraft);
        if (!dirty || Messages.showOkCancelDialog(view, "Введённые значения и выбранные решения будут потеряны.",
                "Закрыть таблицу?", "Закрыть без записи", "Вернуться к таблице", Messages.getQuestionIcon()) == Messages.OK)
            super.doCancelAction();
    }

    /** Применяет именно подтверждённый пакет, не зависящий от строки выбора и текущего фильтра. */
    @Override protected void doOKAction() {
        if (ready == null || !isOKActionEnabled() || table.isEditing()) return;
        try {
            if (!ApplyChangesDialog.apply(project, ready)) return;
            int remaining = model.progress().remaining();
            files = List.of();
            rebuild();
            view.finished(remaining);
            getButton(getOKAction()).setVisible(false);
        } catch (RuntimeException error) {
            failed(error);
        }
    }
}
