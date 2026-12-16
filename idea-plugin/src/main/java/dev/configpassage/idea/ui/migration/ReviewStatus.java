package dev.configpassage.idea.ui.migration;

import dev.configpassage.idea.migration.ComparedPair;
import java.util.ArrayList;
import java.util.List;

/**
 * Общее состояние текущего файла. Применение разрешено после расчёта каждого контура, в том числе с частью решений.
 * @param ready доступны ли запись и переход к следующему файлу
 * @param button подпись основной команды диалога
 * @param message подсказка о следующем действии, ожидании или ошибке
 */
record ReviewStatus(boolean ready, String button, String message) {
    /** Проверяет вкладки в порядке выбора контуров. Первая ошибка имеет приоритет над состоянием ожидания. */
    static ReviewStatus of(List<TargetPanel> panels) {
        boolean calculating = false;
        int unresolved = 0;
        List<String> changed = new ArrayList<>();

        for (TargetPanel panel : panels) {
            if (!panel.error().isEmpty()) return pending(panel.getName() + " · " + panel.error());

            ComparedPair.Result result = panel.result();
            if (result == null) {
                calculating = true;
            } else {
                unresolved += result.preview().unresolved();
                if (result.changed()) changed.add(panel.getName());
            }
        }

        if (calculating) return pending("Обновление предпросмотра…");
        if (unresolved > 0) return new ReviewStatus(!changed.isEmpty(), "Применить файл", "Осталось решений: " + unresolved);
        if (changed.isEmpty()) return new ReviewStatus(true, "Далее", "Нет изменений для записи");
        return new ReviewStatus(true, "Применить файл", "Готово к записи в " + String.join(", ", changed));
    }

    /** Блокирует общую запись и сохраняет сообщение о причине для строки состояния. */
    private static ReviewStatus pending(String reason) {
        return new ReviewStatus(false, "Применить файл", reason);
    }
}
