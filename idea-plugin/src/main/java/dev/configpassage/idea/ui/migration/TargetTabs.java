package dev.configpassage.idea.ui.migration;

import com.intellij.util.ui.JBUI;
import java.awt.AlphaComposite;
import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.Graphics;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.util.List;
import java.util.stream.IntStream;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import javax.swing.JViewport;
import javax.swing.plaf.basic.BasicTabbedPaneUI;

/** Вкладки целевых контуров одного файла. Управляет их подписями, границами и переходом к незакрытым решениям. */
final class TargetTabs extends JTabbedPane {
    /** Регистрирует панель под именем контура и задаёт заголовок, размеры которого Swing обновляет по тексту. */
    void addTarget(String name, TargetPanel panel) {
        panel.setName(name);
        addTab(name, panel);
        if (getTabLayoutPolicy() == SCROLL_TAB_LAYOUT) return;

        JLabel label = new JLabel(name);
        label.putClientProperty("html.disable", true);
        setTabComponentAt(indexOfComponent(panel), label);
    }

    /** {@return панели в том же порядке, в котором контуры показаны пользователю} */
    List<TargetPanel> panels() {
        return IntStream.range(0, getTabCount()).mapToObj(this::panelAt).toList();
    }

    /** {@return содержимое одной вкладки для навигации и обновления заголовка} */
    private TargetPanel panelAt(int index) {
        return (TargetPanel) getComponentAt(index);
    }

    /** Выбирает вкладку по сохранённому имени после создания всех панелей. */
    void select(String name) {
        panels().stream().filter(panel -> name.equals(panel.getName())).findFirst().ifPresent(this::setSelectedComponent);
    }

    /** Обновляет текст заголовка и его доступное представление для текущей темы IDEA. */
    void refreshTitle(TargetPanel panel) {
        int index = indexOfComponent(panel);
        String text = panel.getName() + "  ·  " + panel.status();
        if (text.equals(getTitleAt(index))) return;

        if (getTabComponentAt(index) instanceof JLabel label) label.setText(text);
        setTitleAt(index, text);
    }

    /** {@return следующий незавершённый контур по кругу после готовой активной вкладки или null} */
    TargetPanel nextPending() {
        int active = getSelectedIndex();
        if (active < 0 || !panelAt(active).ready()) return null;

        for (int offset = 1; offset < getTabCount(); offset++) {
            TargetPanel panel = panelAt((active + offset) % getTabCount());
            if (panel.needsAttention()) return panel;
        }
        return null;
    }

    /** Открывает следующий контур этого же файла и переводит фокус к списку параметров. */
    void selectNextPending() {
        TargetPanel next = nextPending();
        if (next != null) {
            setSelectedComponent(next);
            next.focusChoices();
        }
    }

    /** При прокрутке IDEA запоминает ширину активной вкладки. Пересчитывает её после изменения подписи. */
    @Override
    public void doLayout() {
        if (getTabLayoutPolicy() == SCROLL_TAB_LAYOUT && getLayout() instanceof BasicTabbedPaneUI.TabbedPaneLayout layout) {
            layout.calculateLayoutInfo();
        }
        super.doLayout();
    }

    /** После стандартной отрисовки добавляет рамки в видимой части полосы вкладок. */
    @Override
    protected void paintChildren(Graphics graphics) {
        super.paintChildren(graphics);
        Graphics2D overlay = (Graphics2D) graphics.create();
        try {
            if (getTabLayoutPolicy() == SCROLL_TAB_LAYOUT) {
                for (Component child : getComponents()) {
                    if (child instanceof JViewport) overlay.clip(child.getBounds());
                }
            }
            drawBorders(overlay);
        } finally {
            overlay.dispose();
        }
    }

    /** Обводит неактивные контуры цветом темы с прозрачностью, сохраняя штатное выделение активной вкладки. */
    private void drawBorders(Graphics2D graphics) {
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setColor(getForeground());
        graphics.setComposite(AlphaComposite.SrcOver.derive(0.23f));
        int arc = JBUI.scale(8);

        for (int i = 0; i < getTabCount(); i++) {
            if (i == getSelectedIndex()) continue;
            Rectangle tab = getBoundsAt(i);
            tab.grow(-JBUI.scale(2), -JBUI.scale(5));
            graphics.drawRoundRect(tab.x, tab.y, tab.width - 1, tab.height - 1, arc, arc);
        }
    }
}
