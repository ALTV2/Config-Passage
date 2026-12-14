package dev.configpassage.idea.ui.support;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.ui.ScreenUtil;
import java.awt.Rectangle;
import java.awt.Window;
import javax.swing.JButton;
import javax.swing.SwingUtilities;

/** Разворачивает окно миграции на рабочую область текущего монитора и возвращает прежний размер. */
public final class WindowSizeButton extends JButton {
    private Rectangle previous;

    /** Кнопка плагина доступна по умолчанию, в том числе в старых версиях IDEA. */
    public WindowSizeButton() {
        updateAction();
        addActionListener(event -> toggle());
    }

    /** Запрашивает кнопку до показа диалога, а её доступность проверяет в уже созданном заголовке. */
    public void preferTitleBar(DialogWrapper dialog) {
        Window window = dialog.getWindow();
        if (window == null) return;

        if (SystemInfo.isWindows) TitleBarMaximize.enable(dialog);
        DialogControls.onOpen(window, () -> {
            rememberInitialSize(window);
            if (SystemInfo.isMac) setVisible(!TitleBarMaximize.hasZoomButton(window));
            if (SystemInfo.isWindows) TitleBarMaximize.observe(dialog.getRootPane(), this);
        });
    }

    /** Если у развёрнутого окна нет прежних границ, оставляет при восстановлении поля по краям. */
    private void rememberInitialSize(Window window) {
        if (previous != null || !window.getBounds().equals(ScreenUtil.getScreenRectangle(window))) return;
        previous = window.getBounds();
        previous.grow(-previous.width / 10, -previous.height / 10);
        updateAction();
    }

    /** Ограничивает прежние границы рабочей областью, если окно перенесли на другой монитор. */
    private void toggle() {
        Window window = SwingUtilities.getWindowAncestor(this);
        if (window == null) return;

        Rectangle screen = ScreenUtil.getScreenRectangle(window);
        if (previous == null) {
            previous = window.getBounds();
            window.setBounds(screen);
        } else {
            ScreenUtil.moveToFit(previous, screen, null, true);
            window.setBounds(previous);
            previous = null;
        }
        updateAction();
    }

    /** Подсказка и доступное имя описывают следующее действие кнопки. */
    private void updateAction() {
        boolean expand = previous == null;
        String action = expand ? "Развернуть на весь экран" : "Восстановить размер окна";
        setIcon(expand ? AllIcons.General.ExpandComponent : AllIcons.General.CollapseComponent);
        setRolloverIcon(expand ? AllIcons.General.ExpandComponentHover : AllIcons.General.CollapseComponentHover);
        setToolTipText(action);
        getAccessibleContext().setAccessibleName(action);
    }
}
