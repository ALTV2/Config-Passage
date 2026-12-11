package dev.configpassage.idea.ui.decisions;

import com.intellij.icons.AllIcons;
import com.intellij.ui.ScreenUtil;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.function.BooleanSupplier;
import javax.swing.AbstractAction;
import javax.swing.JButton;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.KeyStroke;
import javax.swing.MenuElement;
import javax.swing.MenuSelectionManager;

/** Отдельная стрелка открывает меню общих решений сбоку от основной кнопки. */
final class SharedChoiceButton extends JPanel {
    private final JPopupMenu menu = new JPopupMenu();
    private final JMenuItem shared = new JMenuItem("Для всех нерешённых контуров");
    private final BooleanSupplier available;

    /** Сохраняет независимый выбор по щелчку и открывает общее меню стрелкой или Alt+↓. */
    SharedChoiceButton(JButton local, BooleanSupplier available, Runnable apply) {
        super(new BorderLayout());
        this.available = available;
        JButton arrow = new JButton(AllIcons.General.ChevronLeft);
        arrow.setPreferredSize(new Dimension(JBUI.scale(32), local.getPreferredSize().height));
        String hint = local.getText() + " · " + shared.getText();
        arrow.setToolTipText(hint);
        arrow.getAccessibleContext().setAccessibleName(hint);
        local.addPropertyChangeListener("enabled", event -> arrow.setEnabled(local.isEnabled()));
        arrow.addActionListener(event -> showOptions());

        shared.addActionListener(event -> apply.run());
        menu.add(shared);
        add(local);
        add(arrow, BorderLayout.LINE_END);
        bindShortcut();
    }

    /** Alt+↓ открывает то же меню, пока фокус на одной из двух частей кнопки. */
    private void bindShortcut() {
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, KeyEvent.ALT_DOWN_MASK), "shared");
        getActionMap().put("shared", new AbstractAction() {
            /** Открывает то же меню с клавиатуры. */
            @Override
            public void actionPerformed(ActionEvent event) {
                showOptions();
            }
        });
    }

    /** Выравнивает меню по верхнему краю кнопки. У левой границы экрана использует свободную сторону. */
    private void showOptions() {
        shared.setEnabled(available.getAsBoolean());
        Point origin = getLocationOnScreen();
        Point position = menuPosition(origin, menu.getPreferredSize());
        menu.show(this, position.x - origin.x, position.y - origin.y);
        if (shared.isEnabled()) {
            MenuSelectionManager.defaultManager().setSelectedPath(new MenuElement[]{menu, shared});
        }
    }

    /** Выбирает сторону с доступным местом и удерживает меню в границах экрана, содержащего кнопку. */
    private Point menuPosition(Point origin, Dimension size) {
        Rectangle screen = ScreenUtil.getScreenRectangle(this);
        int gap = JBUI.scale(3);
        int left = origin.x - gap - size.width;
        int right = origin.x + getWidth() + gap;
        int x = left >= screen.x || origin.x - screen.x >= screen.x + screen.width - right ? left : right;
        x = Math.max(screen.x, Math.min(x, screen.x + screen.width - size.width));
        int y = Math.max(screen.y, Math.min(origin.y, screen.y + screen.height - size.height));
        return new Point(x, y);
    }
}
