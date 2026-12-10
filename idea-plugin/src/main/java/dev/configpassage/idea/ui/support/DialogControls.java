package dev.configpassage.idea.ui.support;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Font;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;

/** Стандартные кнопки и контейнеры с одинаковыми отступами во всём окне. */
public final class DialogControls {
    /** Создаёт кнопку, которая вызывает переданное действие в потоке интерфейса Swing. */
    public static JButton button(String label, Runnable action) {
        JButton button = new JButton(label);
        button.addActionListener(event -> action.run());
        return button;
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

    /** Вспомогательные методы компоновки вызываются без создания экземпляра. */
    private DialogControls() {}
}
