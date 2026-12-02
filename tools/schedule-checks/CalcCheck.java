import java.nio.file.*;
import java.time.*;
import java.time.temporal.*;
import java.util.*;

/**
 * A line-by-line Java port of ScheduleCalculator.nextAfter (same java.time calls as the Kotlin code), replayed against the
 * golden vectors produced by the independent Python reference. It proves the java.time semantics agree with the reference
 * (gap/overlap handling, week arithmetic, zones); it is a port, not the Kotlin source itself.
 * Run: java CalcCheck.java ../../app/src/test/resources/schedule/calc_vectors.tsv
 */
public class CalcCheck {
    static Instant at(LocalDate d, int h, int m, ZoneId z) { return ZonedDateTime.ofLocal(LocalDateTime.of(d, LocalTime.of(h, m)), z, null).toInstant(); }

    static Long nextAfter(String type, int hour, int minute, Set<Integer> days, int every, String unit, LocalDate start, LocalDate end, ZoneId zone, long created, long afterMs) {
        Instant after = Instant.ofEpochMilli(afterMs);
        LocalDate afterDate = after.atZone(zone).toLocalDate();
        LocalDate anchor = start != null ? start : Instant.ofEpochMilli(created).atZone(zone).toLocalDate();
        java.util.function.Predicate<LocalDate> inRange = d -> (start == null || !d.isBefore(start)) && (end == null || !d.isAfter(end));
        java.util.function.Predicate<LocalDate> dayOk = d -> days.isEmpty() || days.contains(d.getDayOfWeek().getValue());
        java.util.function.Function<java.util.function.Predicate<LocalDate>, Long> scan = accept -> {
            LocalDate d = (start != null && start.isAfter(afterDate)) ? start : afterDate;
            for (int n = 0; n < 3700; n++) {
                if (end != null && d.isAfter(end)) return null;
                if (inRange.test(d) && accept.test(d)) { Instant c = at(d, hour, minute, zone); if (c.isAfter(after)) return c.toEpochMilli(); }
                d = d.plusDays(1);
            }
            return null;
        };
        switch (type) {
            case "ONCE": { if (start == null) return null; Instant c = at(start, hour, minute, zone); return c.isAfter(after) ? c.toEpochMilli() : null; }
            case "DAILY": return scan.apply(d -> true);
            case "WEEKLY": {
                LocalDate week0 = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                return scan.apply(d -> days.contains(d.getDayOfWeek().getValue())
                    && Math.floorMod(ChronoUnit.WEEKS.between(week0, d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))), (long) every) == 0L);
            }
            default: {
                if (unit.equals("DAYS")) return scan.apply(d -> Math.floorMod(ChronoUnit.DAYS.between(anchor, d), (long) every) == 0L && dayOk.test(d));
                long stepMs = (long) every * (unit.equals("MINUTES") ? 1 : 60) * 60_000L;
                Instant first = at(anchor, hour, minute, zone);
                Instant cand = first;
                if (!after.isBefore(first)) cand = Instant.ofEpochMilli(first.toEpochMilli() + ((after.toEpochMilli() - first.toEpochMilli()) / stepMs + 1) * stepMs);
                for (int n = 0; n < 20000; n++) {
                    LocalDate d = cand.atZone(zone).toLocalDate();
                    if (end != null && d.isAfter(end)) return null;
                    if (inRange.test(d) && dayOk.test(d) && cand.isAfter(after)) return cand.toEpochMilli();
                    cand = cand.plusMillis(stepMs);
                }
                return null;
            }
        }
    }

    public static void main(String[] a) throws Exception {
        int ok = 0, bad = 0;
        for (String line : Files.readAllLines(Paths.get(a[0]))) {
            if (line.isBlank()) continue;
            String[] f = line.split("\t");
            Set<Integer> days = new HashSet<>();
            if (!f[3].equals("-")) for (String d : f[3].split(",")) days.add(Integer.parseInt(d));
            ZoneId zone = f[8].equals("-") ? ZoneId.of(f[10]) : ZoneId.of(f[8]);
            Long got = nextAfter(f[0], Integer.parseInt(f[1]), Integer.parseInt(f[2]), days, Integer.parseInt(f[4]), f[5],
                f[6].equals("-") ? null : LocalDate.parse(f[6]), f[7].equals("-") ? null : LocalDate.parse(f[7]), zone, Long.parseLong(f[9]), Long.parseLong(f[11]));
            Long want = f[12].equals("-") ? null : Long.parseLong(f[12]);
            if (Objects.equals(got, want)) ok++; else { bad++; if (bad <= 5) System.out.println("MISMATCH " + line + " -> java " + got); }
        }
        System.out.println((bad == 0 ? "PASS  " : "FAIL  ") + "Java java.time port agrees with the Python reference on " + ok + "/" + (ok + bad) + " golden vectors");
        System.exit(bad == 0 ? 0 : 1);
    }
}
