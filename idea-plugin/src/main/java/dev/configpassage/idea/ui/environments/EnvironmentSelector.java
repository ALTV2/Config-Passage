package dev.configpassage.idea.ui.environments;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import dev.configpassage.core.environment.EnvironmentConfig;
import dev.configpassage.idea.settings.EnvironmentSettings;
import dev.configpassage.idea.ui.migration.MigrationDialog;
import dev.configpassage.idea.ui.table.TableMigrationDialog;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javax.swing.AbstractButton;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingConstants;
import javax.swing.UIManager;

import static dev.configpassage.idea.ui.support.DialogControls.button;
import static dev.configpassage.idea.ui.support.DialogControls.heading;

/** Выбирает один эталон и независимые целевые контуры из настроек проекта. */
final class EnvironmentSelector extends JPanel {
    static final String START = "Начать миграцию";
    private final Project project;
    private final EnvironmentSettings settings;
    private final JComboBox<String> reference = new JComboBox<>();
    private final JPanel targets = new JPanel();
    private final JScrollPane targetScroll = new JScrollPane();
    private final JLabel targetLabel = new JLabel();
    private final List<JCheckBox> choices = new ArrayList<>();
    private final JTextArea error = new JTextArea();
    private final JLabel mode = new JLabel();
    private final Consumer<Boolean> enableStart;
    private EnvironmentConfig config;

    /** Подготавливает одну и ту же форму для обычного диалога и узкого бокового окна. */
    EnvironmentSelector(Project project, Consumer<Boolean> enableStart) {
        super(new BorderLayout(0, JBUI.scale(12)));
        this.project = project;
        this.enableStart = enableStart;
        settings = project.getService(EnvironmentSettings.class);
        reference.getAccessibleContext().setAccessibleName("Эталон");
        reference.addActionListener(event -> updateSelection());
        targets.setLayout(new BoxLayout(targets, BoxLayout.Y_AXIS));
        add(referenceHeader(), BorderLayout.NORTH);
        add(targetList(), BorderLayout.CENTER);
    }

    /** Подписывается после создания кнопки запуска и загружает выбор из рабочего пространства проекта. */
    void bind(Disposable owner) {
        settings.listen(owner, () -> reload(source(), selectedTargets()), this::restore);
        restore();
    }

    /** Возвращает последнее подтверждённое направление, исключая удалённые и переименованные контуры. */
    private void restore() { reload(settings.lastReference(), settings.lastTargets()); }

    /** Открывает полноразмерное окно выбранного режима. Просмотр не записывает изменения в файлы. */
    void start() {
        String source = source();
        List<String> selected = selectedTargets();
        if (project.isDisposed() || config == null || source == null || selected.isEmpty()) return;

        settings.remember(source, selected);
        DialogWrapper migration = settings.tableMode()
                ? new TableMigrationDialog(project, config, source, selected)
                : new MigrationDialog(project, config, source, selected);
        migration.show();
    }

    /** {@return поле эталона, в котором начинается клавиатурная навигация} */
    JComponent focusTarget() { return reference; }

    /** {@return имя эталона или null, если настройки контуров пока недействительны} */
    private String source() { return (String) reference.getSelectedItem(); }

    /** Перестраивает выбор после сохранения настроек, оставляя отмеченными сохранившиеся контуры. */
    private void reload(String previous, List<String> selected) {
        choices.clear();
        targets.removeAll();
        reference.removeAllItems();
        mode.setText(settings.tableMode() ? "Режим «Таблица»" : "Режим «По файлам»");

        try {
            config = settings.parse(settings.yaml());
            showRoots(previous, selected);
        } catch (IllegalArgumentException ex) {
            config = null;
            setErrorText(ex.getMessage());
        }
        updateSelection();
        resizeTargets();
    }

    /** Восстанавливает отмеченные цели только для прежнего эталона, который остался в настройках. */
    private void showRoots(String previous, List<String> selected) {
        Map<String, Path> roots = config.environments();
        reference.setModel(new DefaultComboBoxModel<>(roots.keySet().toArray(String[]::new)));
        boolean sameSource = previous != null && roots.containsKey(previous);
        if (sameSource) reference.setSelectedItem(previous);
        roots.forEach((name, root) -> addTarget(name, root, sameSource && selected.contains(name)));
        setErrorText(roots.size() < 2 ? "Добавьте ещё один контур в настройках проекта" : null);
    }

    /** Оставляет настройки доступными, даже когда из YAML нельзя прочитать ни одного контура. */
    private void setErrorText(String message) {
        error.setText(message);
        error.setVisible(message != null);
        targets.setVisible(message == null);
        reference.setEnabled(reference.getItemCount() > 0);
    }

    /** Ограничивает начальную высоту списка. Длинные списки прокручиваются отдельно от кнопки запуска. */
    private void resizeTargets() {
        int rows = Math.clamp(choices.size() - 1, 2, 8);
        targetScroll.setPreferredSize(new Dimension(JBUI.scale(390), rows * reference.getPreferredSize().height + 8));
        revalidate();
        repaint();
    }

    /** Оставляет кнопку сразу под коротким списком и разрешает растянуть форму на всю ширину панели. */
    @Override public Dimension getMaximumSize() {
        return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
    }

    /** Показывает имя и путь в проекте, чтобы различить однотипные каталоги нескольких стендов. */
    private void addTarget(String name, Path root, boolean selected) {
        JCheckBox option = new JCheckBox(name, selected);
        option.setToolTipText(root.toString());
        option.getAccessibleContext().setAccessibleDescription(root.toString());
        option.addActionListener(event -> updateSelection());
        choices.add(option);

        JPanel row = new JPanel(new BorderLayout(JBUI.scale(12), 0));
        row.setBorder(JBUI.Borders.empty(2, 4, 2, 8));
        row.add(option, BorderLayout.WEST);
        String path = displayPath(root);
        if (!path.equals(name)) {
            JLabel label = new JLabel(path.isEmpty() ? "." : path, SwingConstants.RIGHT);
            label.setForeground(UIUtil.getContextHelpForeground());
            label.setToolTipText(root.toString());
            row.add(label);
        }
        targets.add(row);
    }

    /** Сокращает путь внутри проекта; внешние каталоги, включая другой диск Windows, показывает целиком. */
    private String displayPath(Path root) {
        Path base = Path.of(project.getBasePath());
        return root.startsWith(base) ? base.relativize(root).toString() : root.toString();
    }

    /** Исключает эталон из целей, разрешает старт с первой отмеченной целью. */
    private void updateSelection() {
        String source = source();
        reference.setToolTipText(config == null || source == null ? null : config.environments().get(source).toString());
        for (JCheckBox option : choices) {
            boolean eligible = !option.getText().equals(source);
            option.setEnabled(eligible);
            if (!eligible) option.setSelected(false);
            option.getParent().setVisible(eligible);
        }

        int count = selectedTargets().size();
        String caption = count == 0 ? "Выберите целевые контуры" : "Целевые контуры · выбрано " + count;
        targetLabel.setText(error.isVisible() ? "Проверьте настройки" : caption);
        enableStart.accept(config != null && source != null && count > 0);
    }

    /** {@return выбранные цели в порядке из конфигурации} */
    private List<String> selectedTargets() {
        return choices.stream().filter(AbstractButton::isSelected).map(AbstractButton::getText).toList();
    }

    /** Размещает выбор под подписью, чтобы длинное имя эталона не вытесняло кнопку настроек. */
    private JPanel referenceHeader() {
        JPanel header = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        JLabel label = heading("Эталонный контур");
        label.setLabelFor(reference);
        header.add(label, BorderLayout.WEST);
        header.add(button("Настройки…", () -> new SettingsDialog(project, settings).show()), BorderLayout.EAST);
        header.add(reference, BorderLayout.SOUTH);
        return header;
    }

    /** Выводит корни в порядке настроек. При ошибке вместо пустого списка показывает причину. */
    private JPanel targetList() {
        JPanel body = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        body.add(targetLabel, BorderLayout.NORTH);
        JPanel content = new JPanel(new BorderLayout());
        content.add(targets, BorderLayout.NORTH);
        content.add(errorMessage(), BorderLayout.CENTER);
        targetScroll.setViewportView(content);
        targetScroll.getAccessibleContext().setAccessibleName("Целевые контуры");
        body.add(targetScroll, BorderLayout.CENTER);
        mode.setForeground(UIUtil.getContextHelpForeground());
        mode.getAccessibleContext().setAccessibleName("Режим миграции");
        body.add(mode, BorderLayout.SOUTH);
        return body;
    }

    /** Оставляет для ошибки место списка, чтобы после исправления настроек окно не пришлось растягивать. */
    private JTextArea errorMessage() {
        error.setBorder(JBUI.Borders.empty(6, 8));
        error.setEditable(false);
        error.setLineWrap(true);
        error.setWrapStyleWord(true);
        error.setOpaque(false);
        error.setColumns(22);
        error.setForeground(UIManager.getColor("Component.errorFocusColor"));
        return error;
    }
}
