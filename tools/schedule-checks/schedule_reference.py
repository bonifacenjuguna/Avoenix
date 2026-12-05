"""
Reference model of the Avoenix scheduler (ScheduleCalculator.kt and ScheduleRunner.kt).
It is NOT the app code: it re-states the same rules so they can be executed and checked here, and it writes the
golden vectors that the Kotlin unit tests (and CalcCheck.java) replay. Standard library only (zoneinfo).
"""
import json, math
from datetime import date, datetime, timedelta, timezone
from zoneinfo import ZoneInfo

MS = 1000
MIN_INTERVAL = 15


def zone_of(s, device):
    return ZoneInfo(s["zone"]) if s.get("zone") else ZoneInfo(device)


def at(d, h, m, zone):
    """Wall clock -> epoch ms. A time in the spring-forward gap lands shifted forward; in the overlap the first one wins."""
    return int(datetime(d.year, d.month, d.day, h, m, tzinfo=zone).astimezone(timezone.utc).timestamp() * MS)


def local_date(ms, zone):
    return datetime.fromtimestamp(ms / MS, tz=zone).date()


def monday(d):
    return d - timedelta(days=d.weekday())


def next_after(s, after_ms, device):
    zone = zone_of(s, device)
    after_d = local_date(after_ms, zone)
    start = date.fromisoformat(s["start"]) if s.get("start") else None
    end = date.fromisoformat(s["end"]) if s.get("end") else None
    anchor = start or local_date(s["created"], zone)
    days = set(s.get("days", []))

    def in_range(d): return (start is None or d >= start) and (end is None or d <= end)
    def day_ok(d): return not days or d.isoweekday() in days

    def scan(accept):
        d = start if (start and start > after_d) else after_d
        for _ in range(3700):
            if end and d > end: return None
            if in_range(d) and accept(d):
                c = at(d, s["h"], s["m"], zone)
                if c > after_ms: return c
            d += timedelta(days=1)
        return None

    t = s["type"]
    if t == "ONCE":
        if not start: return None
        c = at(start, s["h"], s["m"], zone)
        return c if c > after_ms else None
    if t == "DAILY": return scan(lambda d: True)
    if t == "WEEKLY":
        w0 = monday(anchor)
        return scan(lambda d: d.isoweekday() in days and ((monday(d) - w0).days // 7) % s["every"] == 0)
    if t == "CUSTOM":
        if s["unit"] == "DAYS":
            return scan(lambda d: (d - anchor).days % s["every"] == 0 and day_ok(d))
        step = s["every"] * (1 if s["unit"] == "MINUTES" else 60) * 60 * MS
        first = at(anchor, s["h"], s["m"], zone)
        cand = first
        if after_ms >= first: cand = first + ((after_ms - first) // step + 1) * step
        for _ in range(20000):
            d = local_date(cand, zone)
            if end and d > end: return None
            if in_range(d) and day_ok(d) and cand > after_ms: return cand
            cand += step
        return None
    return None


def utc(y, mo, d, h=0, mi=0): return int(datetime(y, mo, d, h, mi, tzinfo=timezone.utc).timestamp() * MS)
def iso(ms): return datetime.fromtimestamp(ms / MS, tz=timezone.utc).strftime("%Y-%m-%d %H:%MZ") if ms is not None else None


def sched(**kw):
    base = dict(v=1, id="s1", flow="f1", type="DAILY", h=8, m=0, days=[], every=1, unit="DAYS", start=None, end=None, zone=None,
                exact=False, grace=60, cond=dict(charging=False, bat=0, net="NONE", idle=False),
                fail=dict(retries=2, delay=5, pause=3, nf=True, ns=False), enabled=True, created=utc(2026, 1, 1))
    base.update(kw)
    return base


# ============================================================================== runner model

class Ports:
    """Fake ports with a virtual clock: nothing here waits for real time."""
    def __init__(self, store, flows, zone="Africa/Nairobi", now=0):
        self.store = store; self.flows = flows; self.zone = zone; self.t = now
        self.executions = []; self.records = []; self.notes = []; self.plans = {}
        self.exec_results = []; self.pre = None; self.unmet_list = []; self.locks = set(); self.busy = False

    def now(self): return self.t
    def load(self, i): return dict(self.store[i]) if i in self.store else None
    def save(self, s): self.store[s["id"]] = dict(s)
    def flow(self, i): return self.flows.get(i)
    def preflight(self, i): return self.pre or ("ok",)
    def unmet(self): return list(self.unmet_list)
    def execute(self, i):
        self.executions.append(self.t)
        if self.busy: return dict(started=False, success=False, detail="busy", busy=True)
        r = self.exec_results.pop(0) if self.exec_results else (True, "ok")
        return dict(started=True, success=r[0], detail=r[1], busy=False)
    def record(self, r): self.records.append(r)
    def plan(self, s):
        active = s["enabled"] and not s.get("paused") and not s.get("done")
        at_ = (s.get("retryAt") or s.get("next")) if active else None
        if at_ is None: self.plans.pop(s["id"], None)
        else: self.plans[s["id"]] = dict(at=at_, kind="RETRY" if s.get("retryAt") else "DUE",
                                          occ=s.get("retryOcc") or s.get("next") or at_, attempt=s.get("attempt", 0))
    def notify(self, note, s, flow, detail): self.notes.append(note)
    def try_lock(self, i):
        if i in self.locks: return False
        self.locks.add(i); return True
    def unlock(self, i): self.locks.discard(i)


def is_active(s): return s["enabled"] and not s.get("paused") and not s.get("done")


def handle(p, sid, kind, occurrence, attempt):
    s = p.load(sid)
    if s is None: return ("gone",)
    if kind != "MANUAL":
        if not is_active(s):
            s2 = dict(s); s2["next"] = None; s2["retryAt"] = None; p.plan(s2); return ("skipped", "inactive")
        if kind == "DUE" and occurrence <= s.get("handled", 0): return ("skipped", "duplicate")
    if not p.try_lock(sid): return ("skipped", "locked")
    try: return _run(p, s, kind, occurrence, attempt)
    finally: p.unlock(sid)


def _run(p, s, kind, occurrence, attempt):
    now = p.now(); manual = kind == "MANUAL"; flow = p.flow(s["flow"])
    if flow is None:
        msg = "The flow this schedule runs no longer exists."
        p.record(dict(result="FAILED", detail=msg, retry=attempt, kind=kind, started=now, ended=now))
        s.update(last="FAILED", paused=msg, next=None, retryAt=None, retryOcc=None, waiting=None); p.save(s); p.plan(s)
        if not manual: p.notify("PAUSED", s, "", msg)
        return ("ran", "FAILED", msg)
    late = max(0, now - occurrence)
    tol = max(s["grace"], 5) * 60 * MS
    if not manual and late > tol:
        return _finish(p, s, flow, kind, occurrence, attempt, now, now, "MISSED", "late", False)
    if not manual:
        unmet = p.unmet()
        if unmet: return _defer(p, s, occurrence, attempt, now, "; ".join(unmet))
    pre = p.preflight(s["flow"])
    if pre[0] == "fail": return _finish(p, s, flow, kind, occurrence, attempt, now, p.now(), "FAILED", pre[1], pre[2])
    started = p.now(); out = p.execute(s["flow"]); ended = p.now()
    if out["busy"]:
        if manual: return _finish(p, s, flow, kind, occurrence, attempt, started, ended, "FAILED", "busy", False)
        return _defer(p, s, occurrence, attempt, ended, "another flow is running")
    return _finish(p, s, flow, kind, occurrence, attempt, started, ended, "SUCCESS" if out["success"] else "FAILED", out["detail"], True)


def _defer(p, s, occurrence, attempt, now, why):
    until = now + 5 * 60 * MS
    s.update(waiting=why, retryAt=until, retryOcc=occurrence, attempt=attempt); p.save(s); p.plan(s)
    return ("deferred", until, why)


def _finish(p, s, flow, kind, occurrence, attempt, started, ended, result, detail, retryable):
    manual = kind == "MANUAL"
    p.record(dict(result=result, detail=detail, retry=attempt, kind=kind, started=started, ended=ended))
    if manual:
        s.update(last=result, lastDetail=detail)
        if result == "SUCCESS": s["fails"] = 0
        p.save(s); return ("ran", result, detail)
    f = s["fail"]
    if result == "FAILED" and retryable and attempt < f["retries"]:
        s.update(last=result, retryAt=ended + f["delay"] * 60 * MS, retryOcc=occurrence, attempt=attempt + 1, waiting=None); p.save(s); p.plan(s)
        return ("ran", result, detail)
    fails = 0 if result == "SUCCESS" else (s.get("fails", 0) + 1 if result == "FAILED" else s.get("fails", 0))
    nxt = None if s["type"] == "ONCE" else next_after(s, max(ended, occurrence), p.zone)
    pause = result == "FAILED" and f["pause"] > 0 and fails >= f["pause"]
    s.update(last=result, handled=occurrence, waiting=None, retryAt=None, retryOcc=None, attempt=0, fails=fails,
             next=None if pause else nxt, done=(nxt is None and not pause), paused=("Paused after %d failed runs" % fails) if pause else None)
    p.save(s); p.plan(s)
    if pause: p.notify("PAUSED", s, flow, detail)
    elif result == "FAILED" and f["nf"]: p.notify("FAILURE", s, flow, detail)
    elif result == "MISSED" and f["nf"]: p.notify("MISSED", s, flow, detail)
    elif result == "SUCCESS" and f["ns"]: p.notify("SUCCESS", s, flow, detail)
    return ("ran", result, detail)


def recover(p, ids):
    for sid in ids:
        s = p.load(sid)
        if s is None: continue
        if not is_active(s): p.plan(s); continue
        now = p.now(); pending = s.get("retryAt") or s.get("next"); occ = s.get("retryOcc") or s.get("next")
        handled = s.get("retryAt") is None and occ is not None and occ <= s.get("handled", 0)
        if pending is not None and occ is not None and not handled and (s.get("retryAt") is not None or pending <= now):
            p.plan(s); continue
        nxt = next_after(s, now, p.zone)
        s.update(next=nxt, done=nxt is None); p.save(s); p.plan(s)
