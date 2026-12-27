package app.binnacle;

/**
 * Which decor the day calls for (owner, 27 Dec): the four seasons, and a few dates that take their
 * place. By the dash's own date only: no weather, no network. Pure, so tests/SeasonTest can walk a year.
 */
final class Season {
    private Season() {}

    static final int NONE = 0, WINTER = 1, SPRING = 2, SUMMER = 3, AUTUMN = 4,
            CHRISTMAS = 5, NEW_YEAR = 6, VALENTINE = 7, APRIL_FOOL = 8, EASTER = 9, MAY_DAY = 10,
            MUSIC = 11, BASTILLE = 12, HALLOWEEN = 13,
            // the surprises of ordinary weeks
            AURORA = 14, BALLOONS = 15, CITY = 16, SPACE = 17, LANTERNS = 18, FOREST = 19;
    private static final int SURPRISES = 6;

    /**
     * What the dash shows: of(), but with nothing special on, every other week (Monday to Sunday) is a
     * surprise (owner, 27 Dec). Drawn at random, all six before one comes back, and always the same for
     * the same day: a restart doesn't change it.
     */
    static int today(int year, int month, int day) {
        int t = of(year, month, day);
        if (t < WINTER || t > AUTUMN) return t;
        int y = year - 1, week = (365 * y + y / 4 - y / 100 + y / 400 + dayOfYear(year, month, day) - 1) / 7;
        if (week % 2 == 0) return t;
        int turn = week / 2, round = turn / SURPRISES;
        int[] order = {0, 1, 2, 3, 4, 5};
        java.util.Random r = new java.util.Random(round * 7919L);
        for (int i = SURPRISES - 1; i > 0; i--) { int k = r.nextInt(i + 1), o = order[i]; order[i] = order[k]; order[k] = o; }
        return AURORA + order[turn % SURPRISES];
    }

    /** month 1-12. A date from before this was written is a clock that isn't set yet: nothing. */
    static int of(int year, int month, int day) {
        if (year < 2026) return NONE;
        int md = month * 100 + day;
        if (md == 1231 || md <= 103) return NEW_YEAR;
        if (month == 12) return CHRISTMAS;                       // the whole month (owner)
        if (month == 10) return HALLOWEEN;                       // the whole month (owner)
        if (md >= 208 && md <= 214) return VALENTINE;            // the week up to it
        if (md == 401) return APRIL_FOOL;
        int fromEaster = dayOfYear(year, month, day) - easter(year);
        if (fromEaster >= -7 && fromEaster <= 1) return EASTER;  // the week before, to Easter Monday
        if (md == 501) return MAY_DAY;
        if (md == 621) return MUSIC;
        if (md == 713 || md == 714) return BASTILLE;
        if (md < 320) return WINTER;
        if (md < 621) return SPRING;
        if (md < 922) return SUMMER;
        return AUTUMN;
    }

    /** The year New Year's decor announces. */
    static int newYear(int year, int month) { return month == 12 ? year + 1 : year; }

    /** Easter Sunday as a day of the year (1 = 1 January): the Gregorian computus. */
    static int easter(int y) {
        int a = y % 19, b = y / 100, c = y % 100, d = b / 4, e = b % 4, f = (b + 8) / 25, g = (b - f + 1) / 3;
        int h = (19 * a + b - d - g + 15) % 30, i = c / 4, k = c % 4, l = (32 + 2 * e + 2 * i - h - k) % 7;
        int m = (a + 11 * h + 22 * l) / 451, n = h + l - 7 * m + 114;
        return dayOfYear(y, n / 31, n % 31 + 1);
    }

    static int dayOfYear(int y, int month, int day) {
        int[] before = {0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334};
        boolean leap = y % 4 == 0 && (y % 100 != 0 || y % 400 == 0);
        return before[month - 1] + day + (leap && month > 2 ? 1 : 0);
    }
}
