package dev.configpassage.idea.ui.support;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Font;
import java.awt.LayoutManager;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import javax.swing.AbstractAction;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JToggleButton;

/** Стандартные кнопки и контейнеры с одинаковыми отступами во всём окне. */
public final class DialogControls {
    /** Создаёт кнопку, которая вызывает переданное действие в потоке интерфейса Swing. */
    public static JButton button(String label, Runnable action) {
        JButton button = new JButton(label);
        button.addActionListener(event -> action.run());
        return button;
    }

    /** Оборачивает команду клавиатуры в действие Swing. Сочетание и область фокуса задаёт компонент. */
    public static AbstractAction keyAction(Runnable command) {
        return new AbstractAction() {
            /** Берёт актуальное состояние выделения в момент нажатия. */
            @Override public void actionPerformed(ActionEvent event) { command.run(); }
        };
    }

    /** Выстраивает связанные элементы в порядке обхода клавишей Tab. */
    public static JPanel row(LayoutManager layout, Component... controls) {
        JPanel panel = new JPanel(layout);
        for (Component control : controls) panel.add(control);
        return panel;
    }

    /** Группирует переключатели там, где всегда должен оставаться один выбранный вариант. */
    public static JPanel options(LayoutManager layout, JToggleButton... controls) {
        ButtonGroup group = new ButtonGroup();
        for (JToggleButton control : controls) group.add(control);
        return row(layout, controls);
    }

    /** Размещает дополнительный компонент у заданного края. Центр занимает всё оставшееся место. */
    public static JPanel withSide(Component center, String edge, Component side) {
        JPanel panel = new JPanel(new BorderLayout(4, 4));
        panel.add(center);
        panel.add(side, edge);
        return panel;
    }

    /** Оформляет заголовок области полужирным вариантом шрифта текущей темы. */
    public static JLabel heading(String title) {
        JLabel label = new JLabel(title);
        label.setFont(label.getFont().deriveFont(Font.BOLD));
        return label;
    }

    /** Откладывает первое чтение VFS до показа диалога, когда IDEA уже установила его модальность. */
    public static void onOpen(Window window, Runnable action) {
        window.addWindowListener(new WindowAdapter() {
            /** Запускает начальное сканирование один раз за время жизни окна. */
            @Override public void windowOpened(WindowEvent event) { action.run(); }
        });
    }

    /** Вспомогательные методы компоновки вызываются без создания экземпляра. */
    private DialogControls() {}
}
