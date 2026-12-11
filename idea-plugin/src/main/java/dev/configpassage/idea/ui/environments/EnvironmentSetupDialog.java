package dev.configpassage.idea.ui.environments;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import javax.swing.JComponent;

/** Выбор направления из меню, контекстных команд и с верхней панели IDEA. */
public final class EnvironmentSetupDialog extends DialogWrapper {
    private final EnvironmentSelector selector;

    /**
     * Закрывает стартовый диалог перед открытием миграции. Отмена сохраняет прежнее направление проекта.
     * @param project открытый проект с локальными папками контуров
     */
    public static void open(Project project) {
        EnvironmentSetupDialog setup = new EnvironmentSetupDialog(project);
        if (setup.showAndGet()) setup.selector.start();
    }

    /** Подключает общую форму к стандартным кнопкам диалога и рассчитывает размер по числу контуров. */
    private EnvironmentSetupDialog(Project project) {
        super(project);
        setTitle("Config Propagation · контуры");
        setOKButtonText(EnvironmentSelector.START);
        setCancelButtonText("Закрыть");
        selector = new EnvironmentSelector(project, this::setOKActionEnabled);
        init();
        selector.bind(getDisposable());
        getWindow().pack();
    }

    /** {@return выбор эталона и целей из настроек проекта} */
    @Override
    protected JComponent createCenterPanel() {
        return selector;
    }

    /** {@return поле эталона для навигации с клавиатуры} */
    @Override
    public JComponent getPreferredFocusedComponent() {
        return selector.focusTarget();
    }
}
