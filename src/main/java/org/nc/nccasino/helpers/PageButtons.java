package org.nc.nccasino.helpers;

/**
 * The page arrows of the mob menus. The main arrow goes forward while there is
 * a page after this one and back from the last page, so with two pages it
 * switches between them. A page with neighbors on both sides also needs a
 * second arrow that goes back.
 */
public final class PageButtons {

    private PageButtons() {
    }

    public static boolean hasNext(int page, int pageSize, int entries) {
        return page * pageSize < entries;
    }

    /** Where the main arrow leads. */
    public static int mainTarget(int page, int pageSize, int entries) {
        return hasNext(page, pageSize, entries) ? page + 1 : Math.max(1, page - 1);
    }

    /** Whether the second arrow, back one page, is needed. */
    public static boolean needsBack(int page, int pageSize, int entries) {
        return page > 1 && hasNext(page, pageSize, entries);
    }
}
