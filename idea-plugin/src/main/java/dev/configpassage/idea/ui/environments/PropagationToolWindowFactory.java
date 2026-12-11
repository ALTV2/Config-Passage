package dev.configpassage.idea.ui.environments;

import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentManager;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import javax.swing.Box;
import javax.swing.JButton;
import org.jetbrains.annotations.NotNull;

/**
 * Открывает выбор контуров в боковой панели IDEA. Для настройки каталогов индекс проекта не нужен.
 * IDEA создаёт содержимое при первом открытии и сама запоминает положение значка.
 */
public final class PropagationToolWindowFactory implements ToolWindowFactory, DumbAware {
    /**
     * Привязывает подписку к содержимому окна, чтобы скрытие сохраняло выбор, а выгрузка освобождала форму.
     * @param project проект, которому принадлежат направления и настройки миграции
     * @param toolWindow зарегистрированное в plugin.xml окно Config Propagation
     */
    @Override
    public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
        JButton start = new JButton(EnvironmentSelector.START);
        EnvironmentSelector selector = new EnvironmentSelector(project, start::setEnabled);
        start.addActionListener(event -> selector.start());
        selector.add(start, BorderLayout.SOUTH);
        selector.setBorder(JBUI.Borders.empty(12));

        Box panel = Box.createVerticalBox();
        panel.setOpaque(true);
        panel.setBackground(selector.getBackground());
        panel.add(selector);
        panel.add(Box.createVerticalGlue());

        ContentManager manager = toolWindow.getContentManager();
        Content content = manager.getFactory().createContent(panel, "", false);
        content.setPreferredFocusableComponent(selector.focusTarget());
        selector.bind(content);
        manager.addContent(content);
    }
}
