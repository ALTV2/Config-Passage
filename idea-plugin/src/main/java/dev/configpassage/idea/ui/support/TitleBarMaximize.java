package dev.configpassage.idea.ui.support;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionHolder;
import com.intellij.openapi.actionSystem.Presentation;
import com.intellij.openapi.actionSystem.impl.ActionButton;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.ui.mac.foundation.Foundation;
import com.intellij.ui.mac.foundation.ID;
import com.intellij.ui.mac.foundation.MacUtil;
import com.intellij.util.ui.UIUtil;
import java.awt.Component;
import java.awt.Window;
import java.awt.event.HierarchyEvent;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.JButton;
import javax.swing.JRootPane;

/** Проверяет кнопку самого окна. Поддержка разворачивания в SDK ещё не гарантирует, что кнопка видна. */
final class TitleBarMaximize {
    private static final long NS_WINDOW_ZOOM_BUTTON = 2L;

    /** Класс работает только с переданным окном и не хранит ссылок на него. */
    private TitleBarMaximize() {}

    /** На Windows IDEA рисует кнопку в своём заголовке. В ранних SDK метода ещё нет. */
    static void enable(DialogWrapper dialog) {
        try {
            DialogWrapper.class.getMethod("setMaximizable", boolean.class).invoke(dialog, true);
        } catch (ReflectiveOperationException ignored) {
            // Старый SDK оставляет управление размером плагину.
        }
    }

    /** IDEA может показать действие после открытия окна. Следим только за кнопкой этого диалога. */
    static void observe(JRootPane root, JButton fallback) {
        AnAction maximize = ActionManager.getInstance().getAction("MaximizeActiveDialog");
        if (maximize == null) return;

        for (Component button : UIUtil.uiTraverser(root)) {
            if (!(button instanceof AnActionHolder holder) || holder.getAction() != maximize) continue;
            listen(button, fallback);
            return;
        }
    }

    /** Синхронизирует резервную кнопку с видимостью системной и доступностью её действия. */
    private static void listen(Component button, JButton fallback) {
        Runnable update = () -> fallback.setVisible(!button.isShowing() || !button.isEnabled());
        button.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) update.run();
        });
        button.addPropertyChangeListener("enabled", event -> update.run());
        // IDEA может отключить само действие, не меняя свойство enabled компонента Swing.
        if (button instanceof ActionButton actionButton) {
            actionButton.getPresentation().addPropertyChangeListener(event -> {
                if (Presentation.PROP_ENABLED.equals(event.getPropertyName())) update.run();
            });
        }
        update.run();
    }

    /** Зелёная кнопка macOS принадлежит AppKit, поэтому проверяем её в главном потоке macOS. */
    static boolean hasZoomButton(Window window) {
        if (!SystemInfo.isJetBrainsJvm) return false;
        try {
            ID nativeWindow = MacUtil.getWindowFromJavaWindow(window);
            if (Foundation.isNil(nativeWindow)) return false;

            AtomicBoolean available = new AtomicBoolean();
            Foundation.executeOnMainThread(true, true, () -> {
                ID zoom = Foundation.invoke(nativeWindow, "standardWindowButton:", NS_WINDOW_ZOOM_BUTTON);
                available.set(!Foundation.isNil(zoom) && Foundation.invoke(zoom, "isEnabled").booleanValue()
                        && !Foundation.invoke(zoom, "isHiddenOrHasHiddenAncestor").booleanValue());
            });
            return available.get();
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }
}
