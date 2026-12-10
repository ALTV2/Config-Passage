package dev.configpassage.idea.ui.environments;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import dev.configpassage.idea.settings.EnvironmentSettings;
import java.awt.Font;
import javax.swing.JComponent;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;

/** Редактирует YAML проекта и сохраняет его по явному подтверждению. */
final class SettingsDialog extends DialogWrapper {
    private final EnvironmentSettings settings;
    private final JTextArea yaml = new JTextArea(16, 58);

    /** Заполняет поле сохранённым текстом, включая комментарии пользователя. */
    SettingsDialog(Project project, EnvironmentSettings settings) {
        super(project);
        this.settings = settings;
        setTitle("Настройки Config Passage");
        setOKButtonText("Сохранить");
        setCancelButtonText("Отмена");
        yaml.getAccessibleContext().setAccessibleName("Настройки YAML");
        yaml.setFont(new Font(Font.MONOSPACED, Font.PLAIN, yaml.getFont().getSize()));
        yaml.setTabSize(2);
        yaml.setText(settings.yaml());
        yaml.setCaretPosition(0);
        init();
    }

    /** {@return редактируемый YAML с прокруткой для больших наборов контуров} */
    @Override
    protected JComponent createCenterPanel() {
        return new JScrollPane(yaml);
    }

    /** {@return поле ввода, получающее фокус при открытии} */
    @Override
    public JComponent getPreferredFocusedComponent() {
        return yaml;
    }

    /** При ошибке показывает причину и оставляет введённый текст для исправления. */
    @Override
    protected void doOKAction() {
        try {
            settings.update(yaml.getText());
            super.doOKAction();
        } catch (IllegalArgumentException ex) {
            setErrorText(ex.getMessage(), yaml);
        }
    }
}
