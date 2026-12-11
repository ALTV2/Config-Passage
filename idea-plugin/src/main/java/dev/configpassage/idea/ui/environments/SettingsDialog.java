package dev.configpassage.idea.ui.environments;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.util.ui.JBUI;
import dev.configpassage.core.environment.EnvironmentConfig.Fields;
import dev.configpassage.idea.settings.EnvironmentSettings;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import javax.swing.ButtonGroup;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;

import static dev.configpassage.idea.ui.support.DialogControls.heading;
import static dev.configpassage.idea.ui.support.DialogControls.withSide;

/** Редактирует один черновик настроек проекта через форму и исходный YAML. */
final class SettingsDialog extends DialogWrapper {
    private final EnvironmentSettings settings;
    private final SettingsForm form;
    private final JRadioButton tableMode = new JRadioButton("Таблица");
    private final JCheckBox splitKeys = new JCheckBox("Отдельная строка для каждого нового ключа");
    private final JTabbedPane tabs = new JTabbedPane();
    private final JTextArea yaml = new JTextArea(16, 58);
    private String initialForm;
    private boolean reverting;

    /** При повреждённых настройках сразу показывает исходный YAML с сообщением об ошибке. */
    SettingsDialog(Project project, EnvironmentSettings settings) {
        super(project);
        this.settings = settings;
        form = new SettingsForm(project);
        setTitle("Настройки Config Propagation");
        setOKButtonText("Сохранить");
        setCancelButtonText("Отмена");
        configureTabs();
        init();

        try {
            loadForm();
        } catch (IllegalArgumentException ex) {
            tabs.setSelectedIndex(1);
            setErrorText(ex.getMessage(), yaml);
        }
        tabs.addChangeListener(event -> switchTab());
    }

    /** Заполняет вкладку YAML исходным текстом до проверки данных и выбора начальной вкладки. */
    private void configureTabs() {
        yaml.getAccessibleContext().setAccessibleName("Настройки YAML");
        yaml.setFont(new Font(Font.MONOSPACED, Font.PLAIN, yaml.getFont().getSize()));
        yaml.setTabSize(2);
        yaml.setText(settings.yaml());
        yaml.setCaretPosition(0);
        tabs.getAccessibleContext().setAccessibleName("Редактор настроек");
        tabs.addTab("Форма", form);
        tabs.addTab("YAML", new JScrollPane(yaml));
    }

    /** Оставляет переключатель вида миграции доступным и над формой, и над исходным YAML. */
    @Override
    protected JComponent createCenterPanel() {
        return withSide(tabs, BorderLayout.NORTH, modeSelector());
    }

    /** Выбор действует при следующем запуске миграции и сохраняется только по кнопке «Сохранить». */
    private JPanel modeSelector() {
        JRadioButton files = new JRadioButton("По файлам");
        ButtonGroup modes = new ButtonGroup();
        modes.add(files);
        modes.add(tableMode);
        (settings.tableMode() ? tableMode : files).setSelected(true);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEADING, JBUI.scale(10), 0));
        buttons.add(files);
        buttons.add(tableMode);
        JPanel header = withSide(buttons, BorderLayout.WEST, heading("Режим миграции"));
        splitKeys.setSelected(settings.splitNewKeys());
        splitKeys.setEnabled(tableMode.isSelected());
        splitKeys.setToolTipText("В таблице новые блоки раскрываются до отдельных ключей. Массивы остаются целыми.");
        tableMode.addItemListener(event -> splitKeys.setEnabled(tableMode.isSelected()));
        header.add(splitKeys, BorderLayout.SOUTH);
        header.setBorder(JBUI.Borders.emptyBottom(8));
        return header;
    }

    /** {@return редактор исходного текста или переключатель вкладок над таблицей} */
    @Override
    public JComponent getPreferredFocusedComponent() {
        return showingForm() ? tabs : yaml;
    }

    /** {@return true, когда пользователь редактирует поля, а не исходный текст} */
    private boolean showingForm() {
        return tabs.getSelectedComponent() == form;
    }

    /** Заполняет форму только после успешной проверки всего YAML. */
    private void loadForm() {
        Fields fields = settings.parse(yaml.getText()).fields();
        form.load(fields);
        initialForm = form.yaml();
    }

    /** Сохраняет исходное оформление и комментарии, если форма осталась без изменений. */
    private String formText() {
        String current = form.yaml();
        return current.equals(initialForm) ? yaml.getText() : current;
    }

    /** Проверяет изменения перед переходом. При ошибке оставляет черновик открытым для исправления. */
    private void switchTab() {
        if (reverting) return;
        try {
            if (showingForm()) loadForm();
            else loadYaml();
            setErrorText(null);
        } catch (IllegalArgumentException ex) {
            reverting = true;
            try {
                tabs.setSelectedIndex(showingForm() ? 1 : 0);
            } finally {
                reverting = false;
            }
            setErrorText(ex.getMessage(), getPreferredFocusedComponent());
        }
    }

    /** Проверяет данные формы до обновления исходного текста. Нетронутый документ сохраняет положение курсора. */
    private void loadYaml() {
        String text = formText();
        settings.parse(text);
        if (text.equals(yaml.getText())) return;

        yaml.setText(text);
        yaml.setCaretPosition(0);
    }

    /** Записывает настройки только после успешной проверки активной вкладки и явного подтверждения. */
    @Override
    protected void doOKAction() {
        try {
            settings.update(showingForm() ? formText() : yaml.getText(), tableMode.isSelected(), splitKeys.isSelected());
            super.doOKAction();
        } catch (IllegalArgumentException ex) {
            setErrorText(ex.getMessage(), getPreferredFocusedComponent());
        }
    }
}
