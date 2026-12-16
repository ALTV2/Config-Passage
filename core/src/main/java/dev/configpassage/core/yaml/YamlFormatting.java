package dev.configpassage.core.yaml;

import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.yaml.YamlDocument.Node;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;

/**
 * Применяет отступы к уже напечатанному YAML. Координаты берутся из повторного разбора, поэтому
 * дефисы и двоеточия внутри текста не трактуются как разметка. Содержимое литерала сдвигается целиком.
 */
final class YamlFormatting {
    /** Желаемое и напечатанное поддеревья вместе со сдвигом относительно исходного отступа. */
    private record Visit(Node desired, Node printed, int shift) {}

    /** Замена диапазона исходного текста. Смещения остаются прежними до общей сборки результата. */
    private record Edit(int start, int end, String replacement) {}

    private final String text;
    private final List<Edit> edits = new ArrayList<>();
    private final String[] lines;
    private final int[] shifts, blanks;
    private final Deque<Visit> pending = new ArrayDeque<>();

    /** Для каждой записи хранит сдвиг её блока до начала следующей записи. */
    private YamlFormatting(String text) {
        this.text = text;
        lines = text.split("\n", -1);
        blanks = new int[lines.length];
        shifts = new int[lines.length];
        Arrays.fill(shifts, Integer.MIN_VALUE);
    }

    /** Обходит синхронно выбранные значения и позиции тех же узлов после печати SnakeYAML. */
    static String apply(Node root, String text, Runnable check) {
        if (root.kind == Kind.SCALAR || root.children.isEmpty()) return text;
        Node printed = YamlDocument.parse(text, check).root;
        YamlFormatting layout = new YamlFormatting(text);
        layout.pending.push(new Visit(root, printed, 0));
        while (!layout.pending.isEmpty()) {
            check.run();
            layout.visit(layout.pending.pop());
        }
        return layout.render();
    }

    /** Устанавливает отступ на строке ключа или дефиса. Значения полей могут начинаться на той же строке. */
    private void visit(Visit visit) {
        Node parent = visit.printed;
        if (parent.flow) {
            flow(visit.desired, parent);
            return;
        }
        boolean list = parent.kind == Kind.LIST;
        for (int i = 0; i < parent.children.size(); i++) {
            Node printed = parent.children.get(i);
            Node desired = visit.desired.children.get(i);
            if (list || i % 2 == 0) {
                mark(printed.entryLine, visit.shift, i == 0 ? 0 : desired.spacing.blanks());
                if (!list) continue;
            }
            value(desired, printed, visit.shift, list);
        }
    }

    /** Значение литерала сдвигаем целиком. Для коллекции передаём новый отступ всем потомкам. */
    private void value(Node desired, Node printed, int parentShift, boolean list) {
        int delta = difference(desired.spacing, printed.spacing);
        if (printed.blockScalar()) {
            body(printed, parentShift, delta);
            return;
        }
        if (printed.children.isEmpty()) return;
        int shift = printed.flow ? parentShift : parentShift + delta;
        if (!printed.flow) {
            if (list) afterDash(printed, desired.spacing, shift, delta);
            else mark(printed.entryLine, shift, desired.spacing.blanks());
        }
        pending.push(new Visit(desired, printed, shift));
    }

    /** Внутри скобок переводит строку только на границе токенов, включая закрывающую скобку. */
    private void flow(Node desired, Node printed) {
        for (int i = 0; i < printed.children.size(); i++) {
            Node child = printed.children.get(i);
            Node layout = desired.children.get(i);
            breakBefore(child.start, layout.flowBreak);
            if (child.flow) pending.push(new Visit(layout, child, 0));
        }
        if (!printed.children.isEmpty()) breakBefore(printed.end - 1, desired.closingBreak);
    }

    /** Заменяет пробел эмиттера перед очередным узлом интервалом исходной компактной коллекции. */
    private void breakBefore(int end, String gap) {
        if (gap == null || gap.isEmpty()) return;
        int start = end;
        while (start > 0 && text.charAt(start - 1) == ' ') start--;
        edits.add(new Edit(start, end, gap));
    }

    /** Отступ меняется только между совместимыми блоками, например при замене списка скаляром он не нужен. */
    private static int difference(YamlSpacing desired, YamlSpacing printed) {
        return desired.indent() < 0 || printed.indent() < 0 ? 0 : desired.indent() - printed.indent();
    }

    /** При совмещении дефиса и первого ключа отступ строки задаёт внешний список. */
    private void mark(int line, int shift, int gap) {
        if (line >= shifts.length || shifts[line] != Integer.MIN_VALUE) return;
        shifts[line] = shift;
        if (line > 0 && !lines[line - 1].isBlank()) blanks[line] = Math.max(0, gap);
    }

    /** В записи «- key» изменяет пробелы после дефиса, сохраняя отступ самого списка. */
    private void afterDash(Node printed, YamlSpacing desired, int shift, int delta) {
        int line = printed.line - 1;
        if (printed.spacing.separateLine()) {
            mark(line, shift, 0);
            return;
        }
        if (delta == 0 && !desired.separateLine()) return;
        int old = printed.spacing.indent();
        int dash = printed.start - old;
        if (dash < 0 || text.charAt(dash) != '-') return;
        String indent = desired.separateLine() ? "\n" + " ".repeat(printed.column + shift)
                : " ".repeat(Math.max(1, old - 1 + delta));
        edits.add(new Edit(dash + 1, printed.start, indent));
    }

    /** Сдвигает все строки литерала одинаково, учитывая явный индикатор отступа вроде |2-. */
    private void body(Node node, int shift, int delta) {
        if (node.spacing.indent() < 0 || node.line >= lines.length) return;
        int indicator = YamlSpacing.indicator(text, node.start);
        if (indicator >= 0 && delta != 0) {
            int width = text.charAt(indicator) - '0' + delta;
            if (width < 1 || width > 9) delta = 0;
            else edits.add(new Edit(indicator, indicator + 1, Integer.toString(width)));
        }
        mark(node.line, shift + delta, 0);
    }

    /** Изменяет только пробелы в начале строки. Окончания и пустые строки внутри текста сохраняются. */
    private void margins() {
        int shift = 0;
        int offset = 0;
        for (int i = 0; i < lines.length; i++) {
            if (shifts[i] != Integer.MIN_VALUE) shift = shifts[i];
            String line = lines[i];
            if (!line.isEmpty() && (shift != 0 || blanks[i] > 0)) {
                int remove = 0;
                while (remove < -shift && remove < line.length() && line.charAt(remove) == ' ') remove++;
                String prefix = "\n".repeat(blanks[i]) + " ".repeat(Math.max(0, shift));
                edits.add(new Edit(offset, offset + remove, prefix));
            }
            offset += line.length() + 1;
        }
    }

    /** Все позиции относятся к одному исходному тексту, даже у нескольких вложенных дефисов на одной строке. */
    private String render() {
        margins();
        if (edits.isEmpty()) return text;
        edits.sort(Comparator.comparingInt(Edit::start));
        StringBuilder result = new StringBuilder(text.length());
        int cursor = 0;
        for (Edit edit : edits) {
            result.append(text, cursor, edit.start).append(edit.replacement);
            cursor = edit.end;
        }
        return result.append(text, cursor, text.length()).toString();
    }
}
