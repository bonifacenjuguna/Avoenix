import java.nio.file.*;
import java.util.*;

/**
 * A port of NotifMatcher (single-condition matching) that uses the same per-character case rules as Kotlin's ignoreCase,
 * replayed against the golden vectors from the Python reference, plus a worst-case timing test for the pattern matcher.
 * (There is no regex option: on Android the regex engine is native and cannot be bounded from Kotlin.)
 * It is a port, not the Kotlin source itself.
 * Run: java MatcherCheck.java ../../app/src/test/resources/notif/matcher_vectors.tsv
 */
public class MatcherCheck {
    static final int MAX_FIELD = 2000, MAX_TERM = 200;

    // Kotlin's Char.equals(other, ignoreCase = true)
    static boolean ceq(char a, char b) {
        if (a == b) return true;
        char ua = Character.toUpperCase(a), ub = Character.toUpperCase(b);
        return ua == ub || Character.toLowerCase(ua) == Character.toLowerCase(ub);
    }
    static boolean regionEq(String a, int ai, String b, int len, boolean cs) {
        if (ai < 0 || ai + len > a.length()) return false;
        for (int i = 0; i < len; i++) if (cs ? a.charAt(ai + i) != b.charAt(i) : !ceq(a.charAt(ai + i), b.charAt(i))) return false;
        return true;
    }
    static boolean contains(String v, String t, boolean cs) { for (int i = 0; i + t.length() <= v.length(); i++) if (regionEq(v, i, t, t.length(), cs)) return true; return false; }

    static boolean glob(String pattern, String value, boolean cs) {
        String p = cs ? pattern : pattern.toLowerCase(Locale.ROOT), v = cs ? value : value.toLowerCase(Locale.ROOT);
        int pi = 0, vi = 0, star = -1, mark = 0;
        while (vi < v.length()) {
            if (pi < p.length() && p.charAt(pi) == '*') { star = pi++; mark = vi; }
            else if (pi < p.length() && (p.charAt(pi) == '?' || p.charAt(pi) == v.charAt(vi))) { pi++; vi++; }
            else if (star >= 0) { pi = star + 1; vi = ++mark; }
            else return false;
        }
        while (pi < p.length() && p.charAt(pi) == '*') pi++;
        return pi == p.length();
    }

    static boolean term(String op, String t, String v, boolean cs) {
        switch (op) {
            case "CONTAINS": return contains(v, t, cs);
            case "EQUALS": return v.length() == t.length() && regionEq(v, 0, t, t.length(), cs);
            case "STARTS_WITH": return v.length() >= t.length() && regionEq(v, 0, t, t.length(), cs);
            case "ENDS_WITH": return v.length() >= t.length() && regionEq(v, v.length() - t.length(), t, t.length(), cs);
            case "PATTERN": return glob(t, v, cs);
            default: return glob(t, v, cs);
        }
    }

    static boolean cond(String field, String op, List<String> terms, boolean all, boolean cs, String title, String text) {
        List<String> ts = new ArrayList<>(); for (String t : terms) { String c = t.length() > MAX_TERM ? t.substring(0, MAX_TERM) : t; if (!c.isEmpty()) ts.add(c); }
        if (ts.isEmpty()) return false;
        List<String> raw = field.equals("TITLE") ? Arrays.asList(title) : field.equals("TEXT") ? Arrays.asList(text) : Arrays.asList(title, text);
        List<String> vals = new ArrayList<>(); for (String v : raw) if (v != null && !v.trim().isEmpty()) vals.add(v.length() > MAX_FIELD ? v.substring(0, MAX_FIELD) : v);
        if (vals.isEmpty()) return false;
        for (String v : vals) {
            boolean ok = all ? true : false;
            for (String t : ts) { boolean m = term(op, t, v, cs); if (all) ok &= m; else ok |= m; }
            if (ok) return true;
        }
        return false;
    }

    public static void main(String[] a) throws Exception {
        int ok = 0, bad = 0;
        for (String line : Files.readAllLines(Paths.get(a[0]))) {
            if (line.isEmpty()) continue;
            String[] f = line.split("\t", -1);
            String title = f[5].equals("\u0001") ? null : f[5], text = f[6].equals("\u0001") ? null : f[6];
            List<String> terms = f[2].isEmpty() ? new ArrayList<>() : Arrays.asList(f[2].split("\u001f", -1));
            boolean got = cond(f[0], f[1], terms, f[3].equals("ALL"), f[4].equals("1"), title, text), want = f[7].equals("1");
            if (got == want) ok++; else { bad++; if (bad <= 5) System.out.println("MISMATCH " + line.replace("\t", " | ") + " -> java " + got); }
        }
        System.out.println((bad == 0 ? "PASS  " : "FAIL  ") + "Java port agrees with the Python reference on " + ok + "/" + (ok + bad) + " golden matcher vectors");

        // worst case for the pattern matcher: a pattern full of * against the longest text it will ever see (both capped)
        String pat = "*a".repeat(99) + "*b";                       // 199 characters, the cap is 200
        String text = "a".repeat(MAX_FIELD);
        long t0 = System.nanoTime(); boolean r = glob(pat, text, false); long ms = (System.nanoTime() - t0) / 1_000_000;
        boolean fast = !r && ms < 2000;
        System.out.println((fast ? "PASS  " : "FAIL  ") + "worst-case pattern (99 stars) against 2000 characters finished in " + ms + " ms and correctly did not match");
        System.exit(bad == 0 && fast ? 0 : 1);
    }
}
