package ua.edu.university.util;

import java.util.Locale;

/**
 * Позначка висоти, яку не вдалося виміряти.
 * <p>
 * Раніше сервіс висот при збої підставляв 250 м, і далі це число йшло у звіт
 * як виміряне: рельєф отримував найвищу оцінку КП з підписом «оптимальний
 * діапазон», а «запасний» кут поруч зі справжніми давав фіктивний перепад
 * висот. Тепер невиміряна висота — {@link #UNKNOWN}, і кожне місце, що її
 * показує, пише «н/д» замість числа.
 */
public final class Elevation {

    /** Висоту не виміряно. NaN, бо значення йде через ті самі {@code double}-параметри. */
    public static final double UNKNOWN = Double.NaN;

    private Elevation() {
    }

    public static boolean isKnown(double elevation) {
        return !Double.isNaN(elevation);
    }

    /** Виміряну висоту форматує за шаблоном (Locale.US), невиміряну подає як «н/д». */
    public static String format(double elevation, String pattern) {
        return format(elevation, Locale.US, pattern);
    }

    /** Те саме в заданій локалі — для підписів, що мають збігатися з фронтендом («338,0 м»). */
    public static String format(double elevation, Locale locale, String pattern) {
        return isKnown(elevation) ? String.format(locale, pattern, elevation) : "н/д";
    }
}
