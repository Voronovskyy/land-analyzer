package ua.edu.university.util;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Ваги чинників КП.
 * <p>
 * Користувач задає не відсотки, а важливість кожного чинника за шкалою 0–10:
 * тримати суму рівно 100 % вручну незручно — підняв одне, мусиш опускати
 * інші. Сервер сам зводить важливості до ваг із сумою 1. Вага 0 прибирає
 * чинник із КП повністю, навіть нейтральні 0,5 за нього не додаються.
 */
public final class SuitabilityWeights {

    /** Ключі чинників в API, у порядку {@link SuitabilityCalculator#FACTOR_NAMES}. */
    public static final List<String> KEYS =
            List.of("relief", "transport", "power", "water", "ecology", "climate");

    public static final int MAX_IMPORTANCE = 10;

    /** Профіль ваг: назва для інтерфейсу та звіту і важливості за шкалою 0–10. */
    public record Preset(String id, String name, Map<String, Integer> importance) {
    }

    /**
     * Сума важливостей у кожному профілі — 20, тож одна поділка повзунка
     * дорівнює 5 % ваги. Значення — робоча чернетка: для дисертації їх ще
     * треба обґрунтувати (метод аналізу ієрархій або джерела).
     */
    public static final List<Preset> PRESETS = List.of(
            preset("STANDARD", "Стандартний", 3, 4, 3, 2, 4, 4),
            preset("RESIDENTIAL", "Житлова забудова", 3, 5, 5, 1, 5, 1),
            preset("AGRICULTURE", "Сільське господарство", 3, 2, 1, 5, 3, 6),
            // Екологія тут ледь важить не випадково: оцінка цього чинника
            // штрафує промзону поруч, а для промислового об'єкта це не мінус.
            preset("INDUSTRIAL", "Промисловий / склад", 3, 6, 6, 2, 1, 2));

    /** Ваги, якими КП рахувався до появи профілів: 15/20/15/10/20/20 %. */
    public static final SuitabilityWeights STANDARD = of(PRESETS.get(0).importance());

    private final double[] weights;

    private SuitabilityWeights(double[] weights) {
        this.weights = weights;
    }

    /**
     * Перевіряє важливості з запиту і зводить їх до ваг із сумою 1.
     *
     * @throws IllegalArgumentException якщо бракує чинника, є невідомий ключ,
     *                                  значення поза [0; 10] або всі нулі
     */
    public static SuitabilityWeights of(Map<String, ? extends Number> importance) {
        if (importance == null) {
            throw new IllegalArgumentException("ваги не передано");
        }
        Set<String> unknown = new TreeSet<>(importance.keySet());
        KEYS.forEach(unknown::remove);
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("невідомі чинники: " + unknown);
        }

        double[] w = new double[KEYS.size()];
        double sum = 0;
        for (int i = 0; i < w.length; i++) {
            String key = KEYS.get(i);
            Number value = importance.get(key);
            if (value == null) {
                throw new IllegalArgumentException("немає ваги для чинника " + key);
            }
            double v = value.doubleValue();
            // Заперечена форма відсікає й NaN: з ним жодне порівняння не істинне.
            if (!(v >= 0 && v <= MAX_IMPORTANCE)) {
                throw new IllegalArgumentException(
                        "вага чинника " + key + " має бути від 0 до " + MAX_IMPORTANCE + ", отримано " + value);
            }
            w[i] = v;
            sum += v;
        }
        if (sum <= 0) {
            throw new IllegalArgumentException("хоча б один чинник має мати вагу, більшу за нуль");
        }
        for (int i = 0; i < w.length; i++) {
            w[i] /= sum;
        }
        return new SuitabilityWeights(w);
    }

    /** Вага чинника в частках одиниці (сума всіх ваг — 1). */
    public double get(int factorIndex) {
        return weights[factorIndex];
    }

    public boolean isStandard() {
        return sameAs(STANDARD);
    }

    /**
     * Назва для звіту. Визначається порівнянням з профілями, а не береться з
     * запиту: інакше у звіт могла б потрапити назва, якій ваги не відповідають.
     */
    public String describe() {
        return matchingPreset().map(Preset::name).orElse("власні, задані вручну");
    }

    /**
     * Id профілю, з яким збігаються ваги, або {@code CUSTOM}. Іде в заголовок
     * відповіді зі звітом: назви кирилицею в HTTP-заголовок не кладемо.
     */
    public String profileId() {
        return matchingPreset().map(Preset::id).orElse("CUSTOM");
    }

    private Optional<Preset> matchingPreset() {
        for (Preset p : PRESETS) {
            if (sameAs(of(p.importance()))) return Optional.of(p);
        }
        return Optional.empty();
    }

    private boolean sameAs(SuitabilityWeights other) {
        for (int i = 0; i < weights.length; i++) {
            if (Math.abs(weights[i] - other.weights[i]) > 1e-9) return false;
        }
        return true;
    }

    private static Preset preset(String id, String name, int... importance) {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (int i = 0; i < KEYS.size(); i++) {
            map.put(KEYS.get(i), importance[i]);
        }
        return new Preset(id, name, Collections.unmodifiableMap(map));
    }
}
