package dev.configpassage.idea.action;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import dev.configpassage.idea.ui.environments.EnvironmentSetupDialog;

/** Открывает выбор эталонного и целевых контуров проекта из меню IDEA. */
public final class CompareYamlAction extends DumbAwareAction {
    /** {@return поток для проверки наличия проекта без обращения к интерфейсу} */
    @Override
    public ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    /** Команда доступна в открытом проекте независимо от выделения в дереве. */
    @Override
    public void update(AnActionEvent event) {
        event.getPresentation().setEnabledAndVisible(event.getProject() != null);
    }

    /** Запускает миграцию по настроенным корневым папкам контуров. */
    @Override
    public void actionPerformed(AnActionEvent event) {
        Project project = event.getProject();
        if (project != null) EnvironmentSetupDialog.open(project);
    }
}
