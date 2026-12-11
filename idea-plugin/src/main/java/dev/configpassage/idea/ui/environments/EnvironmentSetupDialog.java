package dev.configpassage.idea.ui.environments;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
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
import javax.swing.AbstractButton;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.UIManager;

import static dev.configpassage.idea.ui.support.DialogControls.button;

/** Выбирает один эталон и независимые целевые контуры из настроек проекта. */
public final class EnvironmentSetupDialog extends DialogWrapper {
    private final Project project;
    private final EnvironmentSettings settings;
    private final JComboBox<String> reference = new JComboBox<>();
    private final JPanel targets = new JPanel();
    private final JScrollPane targetScroll = new JScrollPane();
    private final JLabel targetLabel = new JLabel();
    private final List<JCheckBox> choices = new ArrayList<>();
    private EnvironmentConfig config;

    /**
     * Запрашивает эталон и цели, сохраняет подтверждённое направление и открывает выбранный вид миграции.
     * Закрытие стартового диалога оставляет предыдущий выбор проекта в силе.
     * @param project открытый проект с локальными папками контуров
     */
    public static void open(Project project) {
        EnvironmentSetupDialog setup = new EnvironmentSetupDialog(project);
        if (!setup.showAndGet()) return;

        String source = (String) setup.reference.getSelectedItem();
        List<String> targets = setup.selectedTargets();
        setup.settings.remember(source, targets);

        DialogWrapper migration = setup.settings.tableMode()
                ? new TableMigrationDialog(project, setup.config, source, targets)
                : new MigrationDialog(project, setup.config, source, targets);
        migration.show();
    }

    /** Подключает проектные настройки и подставляет настроенные имена контуров. */
    private EnvironmentSetupDialog(Project project) {
        super(project);
        this.project = project;
        settings = project.getService(EnvironmentSettings.class);
        setTitle("Config Propagation · контуры");
        setOKButtonText("Начать миграцию");
        setCancelButtonText("Закрыть");
        reference.getAccessibleContext().setAccessibleName("Эталон");
        reference.addActionListener(event -> updateSelection());
        targets.setLayout(new BoxLayout(targets, BoxLayout.Y_AXIS));
        init();
        reload(settings.lastReference(), settings.lastTargets());
    }

    /** Перестраивает выбор после сохранения настроек, оставляя отмеченными сохранившиеся контуры. */
    private void reload(String previous, List<String> selected) {
        choices.clear();
        targets.removeAll();
        reference.removeAllItems();

        try {
            config = settings.parse(settings.yaml());
            Map<String, Path> roots = config.environments();
            reference.setModel(new DefaultComboBoxModel<>(roots.keySet().toArray(String[]::new)));
            boolean sameSource = previous != null && roots.containsKey(previous);
            if (sameSource) reference.setSelectedItem(previous);
            roots.forEach((name, root) -> addTarget(name, root, sameSource && selected.contains(name)));
            setErrorText(roots.size() < 2 ? "Добавьте ещё один контур в настройках проекта" : null);
        } catch (IllegalArgumentException ex) {
            config = null;
            setErrorText(ex.getMessage());
        }
        updateSelection();
        resizeTargets();
    }

    /** Ограничивает высоту списка при большом количестве контуров; остальные цели доступны при прокрутке. */
    private void resizeTargets() {
        int rows = Math.clamp(choices.size() - 1, 2, 6);
        targetScroll.setPreferredSize(new Dimension(440, rows * reference.getPreferredSize().height + 8));
        if (!getWindow().isShowing()) getWindow().pack();
        targets.revalidate();
        targets.repaint();
    }

    /** Показывает имя и путь в проекте, чтобы различить однотипные каталоги нескольких стендов. */
    private void addTarget(String name, Path root, boolean selected) {
        JCheckBox option = new JCheckBox(name, selected);
        option.setToolTipText(root.toString());
        option.getAccessibleContext().setAccessibleDescription(root.toString());
        option.addActionListener(event -> updateSelection());
        choices.add(option);

        JPanel row = new JPanel(new BorderLayout(12, 0));
        row.add(option, BorderLayout.WEST);
        String path = displayPath(root);
        if (!path.equals(name)) {
            JLabel label = new JLabel(path.isEmpty() ? "." : path);
            label.setForeground(UIManager.getColor("Label.infoForeground"));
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
        String source = (String) reference.getSelectedItem();
        reference.setToolTipText(config == null || source == null ? null : config.environments().get(source).toString());
        for (JCheckBox option : choices) {
            boolean eligible = !option.getText().equals(source);
            option.setEnabled(eligible);
            if (!eligible) option.setSelected(false);
            option.getParent().setVisible(eligible);
        }

        int count = selectedTargets().size();
        targetLabel.setText(count == 0 ? "Выберите целевые контуры" : "Целевые контуры · выбрано " + count);
        setOKActionEnabled(config != null && source != null && count > 0);
    }

    /** {@return выбранные цели в порядке из конфигурации} */
    private List<String> selectedTargets() {
        return choices.stream().filter(AbstractButton::isSelected).map(AbstractButton::getText).toList();
    }

    /** {@return выбор эталона для навигации по диалогу с клавиатуры} */
    @Override
    public JComponent getPreferredFocusedComponent() {
        return reference;
    }

    /** Размещает эталон, прокручиваемый список целей и вход в настройки. */
    @Override
    protected JComponent createCenterPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 12));
        panel.add(referenceHeader(), BorderLayout.NORTH);
        panel.add(targetList(), BorderLayout.CENTER);
        return panel;
    }

    /** Объединяет выбор эталона и вход в настройки этого проекта. */
    private JPanel referenceHeader() {
        JPanel header = new JPanel(new BorderLayout(8, 0));
        JLabel label = new JLabel("Эталонный контур");
        label.setLabelFor(reference);
        header.add(label, BorderLayout.WEST);
        header.add(reference, BorderLayout.CENTER);
        header.add(button("Настройки…", this::editSettings), BorderLayout.EAST);
        return header;
    }

    /** После подтверждения настроек заново читает корни и оставляет выбранными доступные контуры. */
    private void editSettings() {
        if (new SettingsDialog(project, settings).showAndGet()) {
            reload((String) reference.getSelectedItem(), selectedTargets());
        }
    }

    /** Прижимает цели в прокручиваемой области к верхнему краю и связывает её с общей подписью. */
    private JPanel targetList() {
        JPanel body = new JPanel(new BorderLayout(0, 4));
        body.add(targetLabel, BorderLayout.NORTH);
        JPanel content = new JPanel(new BorderLayout());
        content.add(targets, BorderLayout.NORTH);
        targetScroll.setViewportView(content);
        targetScroll.getAccessibleContext().setAccessibleName("Целевые контуры");
        body.add(targetScroll, BorderLayout.CENTER);
        return body;
    }
}
