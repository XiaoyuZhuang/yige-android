package com.quartermark.app;

import android.content.Context;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.NavigableMap;

final class SlotPlan {
    static final long MINUTE = 60_000L;
    private static final int SEARCH_MINUTES = 3 * 24 * 60;
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);

    static final class Slot {
        final long start;
        final long end;

        Slot(long start, long end) {
            this.start = start;
            this.end = end;
        }
    }

    final ZoneId zone = ZoneId.systemDefault();
    private final NavigableMap<Long, Integer> periods;
    private final boolean timed;
    private final int start;
    private final int end;

    SlotPlan(Store store) {
        periods = store.periods();
        timed = store.timed() && store.start() != store.end();
        start = store.start();
        end = store.end();
    }

    static String clock(long at) {
        return CLOCK.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()));
    }

    static String minuteOfDay(int minutes) {
        return String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60);
    }

    static String displayTime(Context context, long at, long now) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        LocalDate date = Instant.ofEpochMilli(at).atZone(zone).toLocalDate();
        if (date.equals(today)) return clock(at);
        if (date.equals(today.plusDays(1))) return context.getString(R.string.next_day_prefix, clock(at));
        return DateTimeFormatter.ofPattern("M/d HH:mm", Locale.ROOT).format(Instant.ofEpochMilli(at).atZone(zone));
    }

    ZonedDateTime local(long at) { return Instant.ofEpochMilli(at).atZone(zone); }

    private boolean boundary(long at) {
        return local(at).getMinute() % periods.floorEntry(at).getValue() == 0;
    }

    Slot endingAt(long at) {
        // The preceding boundary also handles the single shortened or lengthened slot at a cadence change.
        long previous = at - MINUTE;
        while (!boundary(previous)) previous -= MINUTE;
        return new Slot(previous, at);
    }

    List<Slot> forDay(LocalDate date) {
        long dayStart = date.atStartOfDay(zone).toInstant().toEpochMilli();
        long dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        List<Slot> slots = new ArrayList<>();
        if (dayEnd <= dayStart) return slots;
        long previous = endingAt(dayStart).start;
        for (long at = dayStart; at <= dayEnd + 60 * MINUTE; at += MINUTE) {
            if (!boundary(at)) continue;
            if (previous >= dayEnd) break;
            if (previous >= dayStart) slots.add(new Slot(previous, at));
            previous = at;
        }
        return slots;
    }

    private LocalDate windowDate(long at) {
        ZonedDateTime time = local(at);
        int minutes = time.getHour() * 60 + time.getMinute();
        LocalDate date = time.toLocalDate();
        if (start < end) return minutes >= start && minutes < end ? date : null;
        if (minutes >= start) return date;
        return minutes < end ? date.minusDays(1) : null;
    }

    boolean allows(long at) { return !timed || windowDate(at) != null; }

    boolean sameWindow(long a, long b) {
        if (!timed) return true;
        LocalDate aDate = windowDate(a);
        return aDate != null && aDate.equals(windowDate(b));
    }

    long nextAlarm(long now) {
        long at = Math.floorDiv(now, MINUTE) * MINUTE + MINUTE;
        for (int minute = 0; minute < SEARCH_MINUTES; minute++, at += MINUTE) {
            if (boundary(at) && allows(at)) return at;
        }
        return 0;
    }

    long lastAlarm(long floor, long now) {
        long at = Math.floorDiv(now, MINUTE) * MINUTE;
        long lookBack = Math.max(floor, at - 60 * MINUTE);
        for (; at >= lookBack; at -= MINUTE) {
            if (boundary(at) && sameWindow(at, now)) return at;
        }
        return 0;
    }
}
