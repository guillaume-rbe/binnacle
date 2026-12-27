package app.binnacle;

/** The decor's calendar: the owner's dates, Easter against known years, and no day without a decor. */
public class SeasonTest {
    static int failed;
    static void is(String what, int got, int want) {
        boolean ok = got == want;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": " + got + ", wanted " + want));
        if (!ok) failed++;
    }

    public static void main(String[] a) {
        is("clock not set", Season.of(1970, 1, 1), Season.NONE);
        is("1 December", Season.of(2027, 12, 1), Season.CHRISTMAS);
        is("30 December", Season.of(2027, 12, 30), Season.CHRISTMAS);
        is("31 December", Season.of(2027, 12, 31), Season.NEW_YEAR);
        is("announces the next year", Season.newYear(2027, 12), 2028);
        is("3 January", Season.of(2028, 1, 3), Season.NEW_YEAR);
        is("announces this year", Season.newYear(2028, 1), 2028);
        is("4 January", Season.of(2027, 1, 4), Season.WINTER);
        is("10 January", Season.of(2027, 1, 10), Season.WINTER);
        is("7 February", Season.of(2027, 2, 7), Season.WINTER);
        is("8 February", Season.of(2027, 2, 8), Season.VALENTINE);
        is("14 February", Season.of(2027, 2, 14), Season.VALENTINE);
        is("15 February", Season.of(2027, 2, 15), Season.WINTER);
        is("Easter 2027 is 28 March", Season.easter(2027), Season.dayOfYear(2027, 3, 28));
        is("Easter 2028 is 16 April", Season.easter(2028), Season.dayOfYear(2028, 4, 16));
        is("Easter 2029 is 1 April", Season.easter(2029), Season.dayOfYear(2029, 4, 1));
        is("Easter 2030 is 21 April", Season.easter(2030), Season.dayOfYear(2030, 4, 21));
        is("Easter Monday 2027", Season.of(2027, 3, 29), Season.EASTER);
        is("after Easter 2027", Season.of(2027, 3, 30), Season.SPRING);
        is("1 April", Season.of(2027, 4, 1), Season.APRIL_FOOL);
        is("1 April on Easter day", Season.of(2029, 4, 1), Season.APRIL_FOOL);
        is("1 May", Season.of(2027, 5, 1), Season.MAY_DAY);
        is("21 June", Season.of(2027, 6, 21), Season.MUSIC);
        is("22 June", Season.of(2027, 6, 22), Season.SUMMER);
        is("14 July", Season.of(2027, 7, 14), Season.BASTILLE);
        is("22 September", Season.of(2027, 9, 22), Season.AUTUMN);
        is("1 October", Season.of(2027, 10, 1), Season.HALLOWEEN);
        is("31 October", Season.of(2027, 10, 31), Season.HALLOWEEN);
        is("1 November", Season.of(2027, 11, 1), Season.AUTUMN);
        int[] len = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
        int bare = 0;
        for (int m = 1; m <= 12; m++) for (int d = 1; d <= len[m - 1]; d++) if (Season.of(2027, m, d) == Season.NONE) bare++;
        is("every day has a decor", bare, 0);
        if (failed > 0) System.exit(1);
    }
}
