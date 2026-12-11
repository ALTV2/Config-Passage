package dev.configpassage.idea.ui.environments;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import dev.configpassage.core.environment.EnvironmentConfig.Fields;
import dev.configpassage.idea.settings.EnvironmentSettings;
import java.awt.Font;
import javax.swing.JComponent;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;

/** Редактирует один черновик настроек проекта через форму и исходный YAML. */
final class SettingsDialog extends DialogWrapper {
    private final EnvironmentSettings settings;
    private final SettingsForm form;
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
        yaml.getAccessibleContext().setAccessibleName("Настройки YAML");
        yaml.setFont(new Font(Font.MONOSPACED, Font.PLAIN, yaml.getFont().getSize()));
        yaml.setTabSize(2);
        yaml.setText(settings.yaml());
        yaml.setCaretPosition(0);
        tabs.getAccessibleContext().setAccessibleName("Редактор настроек");
        tabs.addTab("Форма", form);
        tabs.addTab("YAML", new JScrollPane(yaml));
        init();

        try {
            loadForm();
        } catch (IllegalArgumentException ex) {
            tabs.setSelectedIndex(1);
            setErrorText(ex.getMessage(), yaml);
        }
        tabs.addChangeListener(event -> switchTab());
    }

    /** {@return два представления одной конфигурации с общей кнопкой сохранения} */
    @Override
    protected JComponent createCenterPanel() {
        return tabs;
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
            if (showingForm()) {
                loadForm();
            } else {
                String text = formText();
                settings.parse(text);
                if (!text.equals(yaml.getText())) {
                    yaml.setText(text);
                    yaml.setCaretPosition(0);
                }
            }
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

    /** Записывает настройки только после успешной проверки активной вкладки и явного подтверждения. */
    @Override
    protected void doOKAction() {
        try {
            settings.update(showingForm() ? formText() : yaml.getText());
            super.doOKAction();
        } catch (IllegalArgumentException ex) {
            setErrorText(ex.getMessage(), getPreferredFocusedComponent());
        }
    }
}
