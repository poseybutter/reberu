package reberu.core.support;

import java.time.LocalDate;

public final class SupportedDates {

    public static final int MIN_YEAR = 2000;
    public static final int MAX_YEAR = 2100;

    private SupportedDates() {
    }

    public static boolean supports(int year) {
        return year >= MIN_YEAR && year <= MAX_YEAR;
    }

    public static boolean supports(LocalDate date) {
        return supports(date.getYear());
    }
}
