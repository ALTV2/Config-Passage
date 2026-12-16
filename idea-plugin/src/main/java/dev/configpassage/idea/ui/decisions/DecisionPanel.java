package dev.configpassage.idea.ui.decisions;

import com.intellij.openapi.project.Project;
import com.intellij.ui.components.JBList;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import java.awt.BorderLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javax.swing.DefaultListModel;
import javax.swing.JCheckBox;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;

/** Показывает добавления и удаления из списков. Запоминает решения только для текущего контура. */
public final class DecisionPanel extends JPanel {
    private final LinkedHashMap<String, Decision> decisions = new LinkedHashMap<>();
    private final JCheckBox onlyUnresolved = new JCheckBox("Только нерешённые", true);
    private final DefaultListModel<Change> visibleChanges = new DefaultListModel<>();
    private final JBList<Change> list = new JBList<>(visibleChanges);
    private List<Change> changes = List.of();
    private boolean updatingRows;
    private final DecisionButtons buttons;
    private final Project project;
    private final FileDecisions group;
    private boolean inherited;
    private final Runnable onChange;
    private final Consumer<Change> onSelect;

    /**
     * Создаёт список изменений одной цели и кнопки принятия решения.
     * @param project проект для редактора ручного значения
     * @param onChange пересчитывает предпросмотр после смены решения
     * @param onSelect показывает выбранный фрагмент, а при пустом списке — весь файл
     * @param group связывает решения нескольких целей; при единственной цели передаётся null
     * @param placeholderText текст заглушки для текущего проекта
     */
    public DecisionPanel(Project project, Runnable onChange, Consumer<Change> onSelect,
                         FileDecisions group, String placeholderText) {
        super(new BorderLayout(4, 4));
        this.project = project;
        this.group = group;
        this.onChange = onChange;
        this.onSelect = onSelect;
        if (group != null) group.add(this);

        buttons = new DecisionButtons(placeholderText,
                group == null ? null : () -> group.hasUnresolved(selected()), this::decide);
        configureList(placeholderText);
        onlyUnresolved.addActionListener(event -> refresh(selected() == null ? lastDecision() : selected()));

        add(onlyUnresolved, BorderLayout.NORTH);
        add(new JScrollPane(list));
        add(buttons, BorderLayout.SOUTH);
    }

    /** Запрашивает ручной ввод один раз. Отмена оставляет решения во всех контурах прежними. */
    private void decide(Choice choice, boolean shared) {
        Change change = selected();
        if (change == null || shared && !group.hasUnresolved(change)) return;

        ValueDialog.choose(project, change, choice, decision(change), shared).ifPresent(value -> {
            if (shared) group.apply(change, value);
            else choose(change, value);
        });
    }

    /** Настраивает отображение и навигацию по путям мышью и клавиатурой. */
    private void configureList(String placeholderText) {
        list.getAccessibleContext().setAccessibleName("Изменения YAML");
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new ChangeRenderer(decisions, placeholderText));
        list.setVisibleRowCount(8);
        list.setFixedCellHeight(list.getFontMetrics(list.getFont()).getHeight() + 8);
        ToolTipManager.sharedInstance().registerComponent(list);

        list.addListSelectionListener(event -> {
            if (!updatingRows && !event.getValueIsAdjusting()) selectionChanged();
        });
        listenForRepeatClick();
    }

    /** Вместе с локальным diff переключает набор команд на добавление или подтверждение удаления. */
    private void selectionChanged() {
        buttons.showFor(selected());
        onSelect.accept(selected());
    }

    /** Обрабатывает повторный выбор строки, для которого Swing не создаёт события смены выделения. */
    private void listenForRepeatClick() {
        list.addMouseListener(new MouseAdapter() {
            /** Двойной щелчок принимает эталон только для ещё не решённой строки текущего контура. */
            @Override
            public void mouseClicked(MouseEvent event) {
                int index = list.getSelectedIndex();
                if (index < 0 || !SwingUtilities.isLeftMouseButton(event)) return;
                if (!list.getCellBounds(index, index).contains(event.getPoint())) return;
                if (event.getClickCount() == 2 && !selected().removal() && !decided(selected())) decide(Choice.REFERENCE, false);
                else onSelect.accept(selected());
            }
        });
    }

    /**
     * Восстанавливает выбор после открытия файла или переключения режима новой копии.
     * @param changes ручные решения, доступные в выбранном режиме
     * @param saved решения из актуального черновика этой цели
     * @param fields унаследованы ли начальные значения из эталона при редактировании по полям
     */
    public void reset(List<Change> changes, Map<String, Decision> saved, boolean fields) {
        inherited = fields;
        this.changes = changes;
        decisions.clear();
        decisions.putAll(saved);

        onlyUnresolved.setVisible(!fields && !changes.isEmpty());
        String empty = changes.isEmpty() ? "Нет ручных решений" : "Все решения приняты";
        list.setEmptyText(empty);
        refresh(null);
    }

    /** Возвращает последний изменённый путь даже после восстановления черновика этого файла. */
    private Change lastDecision() {
        Map.Entry<String, Decision> last = decisions.lastEntry();
        return last == null ? null : changes.stream().filter(c -> c.path().equals(last.getKey())).findFirst().orElse(null);
    }

    /** Перестраивает видимые строки при смене фильтра или пары файлов и сохраняет выделение, если оно видно. */
    private void refresh(Change selected) {
        List<Change> rows = filtering()
                ? changes.stream().filter(change -> !decisions.containsKey(change.path())).toList() : changes;
        updateRows(() -> {
            visibleChanges.clear();
            visibleChanges.addAll(rows);
        }, selected == null ? 0 : Math.max(0, rows.indexOf(selected)));
    }

    /** По полям новой копии показываются также значения, унаследованные из эталона. */
    private boolean filtering() {
        return onlyUnresolved.isVisible() && onlyUnresolved.isSelected();
    }

    /** После обновления модели выбирает ближайшую доступную строку и один раз уведомляет окно. */
    private void updateRows(Runnable update, int preferredIndex) {
        updatingRows = true;
        try {
            update.run();
            if (!visibleChanges.isEmpty()) {
                list.setSelectedIndex(Math.min(preferredIndex, visibleChanges.size() - 1));
                list.ensureIndexIsVisible(list.getSelectedIndex());
            }
        } finally {
            updatingRows = false;
        }

        list.getAccessibleContext().setAccessibleDescription(visibleChanges.isEmpty() ? list.getEmptyText().getText() : null);
        selectionChanged();
    }

    /** Возвращает управление стрелками списку после явного перехода от файла к параметру. */
    public void focusSelection() {
        list.requestFocusInWindow();
    }

    /** {@return выбранное различие или null, когда показанный список пуст} */
    public Change selected() {
        return list.getSelectedValue();
    }

    /** {@return независимый снимок выбранных решений для фоновой задачи} */
    public Map<String, Decision> decisions() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(decisions));
    }

    /** Находит незаполненное добавление по пути в эталоне, включая элементы переставленных списков. */
    Change unresolved(String referencePath) {
        if (inherited) return null;
        return changes.stream().filter(c -> c.referencePath().equals(referencePath) && !decided(c)).findFirst().orElse(null);
    }

    /** Обновляет выбранную или фоновую строку и сохраняет выделение соседнего параметра. */
    void choose(Change change, Decision decision) {
        decisions.putLast(change.path(), decision);
        if (filtering()) {
            int removed = visibleChanges.indexOf(change);
            int selected = list.getSelectedIndex();
            updateRows(() -> visibleChanges.remove(removed), selected > removed ? selected - 1 : selected);
        } else list.repaint();
        onChange.run();
    }

    /** {@return выбранное значение строки или {@code null}, пока пользователь не принял решение} */
    public Decision decision(Change change) {
        return decisions.get(change.path());
    }

    /** {@return задано ли для строки явное решение} */
    public boolean decided(Change change) {
        return decision(change) != null;
    }
}
