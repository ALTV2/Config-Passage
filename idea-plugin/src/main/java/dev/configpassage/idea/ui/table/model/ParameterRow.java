package dev.configpassage.idea.ui.table.model;

import java.util.List;
import java.util.Locale;

/**
 * Одна строка для всех выбранных контуров. Совпадающие имена ключей в разных файлах остаются независимыми.
 * @param file сравнение по относительному пути
 * @param key путь в эталоне или подпись служебной строки
 * @param reference исходное значение для просмотра и копирования
 * @param cells ячейки в порядке выбора целей, пустой список при ошибке чтения
 * @param automatic признак информационной строки, которая не требует ручного решения
 */
public record ParameterRow(ComparedFile file, String key, String reference, List<DecisionCell> cells, boolean automatic) {
    /** {@return читаемое имя операции для корня нового файла или полный путь в эталоне} */
    public String label() {
        if (!key.equals("$")) {
            for (DecisionCell cell : cells) {
                if (cell.removal()) return cell.change().path();
            }
            return key;
        }
        return cells.stream().anyMatch(cell -> cell.change() != null && !cell.target().missingFile())
                ? "Документ целиком" : "Новый файл";
    }

    /** Сравнивает логический адрес при обновлении модели, когда сами экземпляры строк уже заменены. */
    public boolean sameParameter(ParameterRow previous) {
        return previous != null && file.path().equals(previous.file.path()) && key.equals(previous.key);
    }

    /** {@return число ячеек этой строки, которые ещё требуют выбора пользователя} */
    public int pending() {
        int count = 0;
        for (DecisionCell cell : cells) if (cell.pending()) count++;
        return count;
    }

    /** Ищет по пути файла, имени сервиса и полному пути YAML без обращения к значениям и секретам. */
    boolean matches(String query) {
        return query.isEmpty() || file.path().toLowerCase(Locale.ROOT).contains(query)
                || label().toLowerCase(Locale.ROOT).contains(query);
    }

    /** Возвращает первую нерешённую цель, иначе первую цель с изменением. */
    public int preferred() {
        for (int i = 0; i < cells.size(); i++) if (cells.get(i).pending()) return i;
        for (int i = 0; i < cells.size(); i++) {
            DecisionCell cell = cells.get(i);
            if (cell.change() != null || automatic && !cell.value().isEmpty()) return i;
        }
        return 0;
    }
}
