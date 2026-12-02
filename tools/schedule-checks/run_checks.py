import json, os, sys
from datetime import date
sys.path.insert(0, os.path.dirname(__file__))
from schedule_reference import *

OUT = os.path.join(os.path.dirname(__file__), "..", "..", "app", "src", "test", "resources", "schedule")
results = []

def check(name, fn):
    try: fn(); results.append((name, True, ""))
    except AssertionError as e: results.append((name, False, "assertion: %s" % e))
    except Exception as e: results.append((name, False, "%s: %s" % (type(e).__name__, e)))

def eq(got, want, label=""):
    assert got == want, "%s expected %s, got %s" % (label, iso(want) if isinstance(want, int) else want, iso(got) if isinstance(got, int) else got)

NY, NBO, LON = "America/New_York", "Africa/Nairobi", "Europe/London"

# ======================================================================== calculator: expectations written by hand
def t_once_future(): eq(next_after(sched(type="ONCE", h=9, m=30, start="2026-12-01"), utc(2026, 11, 29), NBO), utc(2026, 12, 1, 6, 30))   # 09:30 EAT = 06:30Z
def t_once_past(): eq(next_after(sched(type="ONCE", h=9, m=30, start="2026-11-01"), utc(2026, 11, 29), NBO), None)
def t_once_same_day_later(): eq(next_after(sched(type="ONCE", h=20, start="2026-11-29"), utc(2026, 11, 29, 8), NBO), utc(2026, 11, 29, 17))
def t_daily_today_or_tomorrow():
    s = sched(h=8)
    eq(next_after(s, utc(2026, 11, 29, 4), NBO), utc(2026, 11, 29, 5))          # 05:00Z is 08:00 EAT today
    eq(next_after(s, utc(2026, 11, 29, 5), NBO), utc(2026, 11, 30, 5))          # strictly after
def t_weekly_mon_wed():
    s = sched(type="WEEKLY", days=[1, 3], h=7, start="2026-11-01")              # 2026-11-30 is a Monday
    eq(next_after(s, utc(2026, 11, 29, 12), NBO), utc(2026, 11, 30, 4))
    eq(next_after(s, utc(2026, 11, 30, 4), NBO), utc(2026, 12, 2, 4))           # Wednesday
def t_weekly_every_2_weeks():
    s = sched(type="WEEKLY", days=[1], every=2, h=7, start="2026-11-02")        # Monday 2 Nov is week 0
    eq(next_after(s, utc(2026, 11, 3), NBO), utc(2026, 11, 16, 4))              # skips 9 Nov
def t_custom_hours():
    s = sched(type="CUSTOM", unit="HOURS", every=6, h=8, start="2026-11-29")    # 08:00, 14:00, 20:00, 02:00 ...
    eq(next_after(s, utc(2026, 11, 29, 5, 1), NBO), utc(2026, 11, 29, 11))
    eq(next_after(s, utc(2026, 11, 29, 11), NBO), utc(2026, 11, 29, 17))
def t_custom_days():
    s = sched(type="CUSTOM", unit="DAYS", every=3, h=8, start="2026-11-01")
    eq(next_after(s, utc(2026, 11, 5), NBO), utc(2026, 11, 7, 5))               # 1, 4, 7 Nov
def t_custom_weekday_filter():
    s = sched(type="CUSTOM", unit="HOURS", every=12, h=8, days=[1, 2, 3, 4, 5], start="2026-11-06")   # Fri 6 Nov
    eq(next_after(s, utc(2026, 11, 6, 6), NBO), utc(2026, 11, 6, 17))           # Fri 20:00
    eq(next_after(s, utc(2026, 11, 6, 17), NBO), utc(2026, 11, 9, 5))           # Sat/Sun skipped: Mon 08:00
def t_end_inclusive():
    s = sched(h=8, end="2026-12-01")
    eq(next_after(s, utc(2026, 12, 1, 4), NBO), utc(2026, 12, 1, 5))
    eq(next_after(s, utc(2026, 12, 1, 5), NBO), None)
def t_start_in_future(): eq(next_after(sched(h=8, start="2027-01-10"), utc(2026, 11, 29), NBO), utc(2027, 1, 10, 5))
def t_dst_spring_day_is_23h():
    s = sched(h=8, start="2026-03-01")
    a = next_after(s, utc(2026, 3, 7, 12), NY); b = next_after(s, a, NY)
    eq(a, utc(2026, 3, 7, 13)); eq(b, utc(2026, 3, 8, 12))                      # 08:00 EST is 13:00Z; the next day 08:00 EDT is 12:00Z
    assert (b - a) == 23 * 3600 * MS, "spring-forward day must be 23 h long"
def t_dst_fall_day_is_25h():
    s = sched(h=8, start="2026-10-01")
    a = next_after(s, utc(2026, 10, 31, 10), NY); b = next_after(s, a, NY)   # 08:00 EDT = 12:00Z, then 08:00 EST = 13:00Z
    assert (b - a) == 25 * 3600 * MS, "fall-back day must be 25 h long"
def t_dst_gap_shifts_forward(): eq(next_after(sched(h=2, m=30, start="2026-03-08"), utc(2026, 3, 8), NY), utc(2026, 3, 8, 7, 30))   # 02:30 does not exist -> 03:30 EDT
def t_dst_overlap_first(): eq(next_after(sched(h=1, m=30, start="2026-11-01"), utc(2026, 11, 1), NY), utc(2026, 11, 1, 5, 30))      # 01:30 happens twice -> the first (EDT)
def t_follows_device_zone():
    s = sched(h=8, start="2026-11-01")                                           # no pinned zone
    eq(next_after(s, utc(2026, 11, 29), NBO), utc(2026, 11, 29, 5))
    eq(next_after(s, utc(2026, 11, 29), LON), utc(2026, 11, 29, 8))             # phone moved: still 08:00 local
def t_pinned_zone_ignores_device():
    s = sched(h=8, start="2026-11-01", zone=NY)
    eq(next_after(s, utc(2026, 11, 29), NBO), next_after(s, utc(2026, 11, 29), LON))
    eq(next_after(s, utc(2026, 11, 29), LON), utc(2026, 11, 29, 13))
def t_never_again():
    eq(next_after(sched(type="WEEKLY", days=[1], start="2026-11-02", end="2026-11-03"), utc(2026, 11, 4), NBO), None)

for n, f in [("once in the future", t_once_future), ("once in the past is never", t_once_past), ("once later today", t_once_same_day_later),
             ("daily: today if still ahead, strictly after", t_daily_today_or_tomorrow), ("weekly Mon+Wed", t_weekly_mon_wed),
             ("weekly every 2 weeks", t_weekly_every_2_weeks), ("custom every 6 hours", t_custom_hours), ("custom every 3 days", t_custom_days),
             ("custom with weekday filter skips weekend", t_custom_weekday_filter), ("end date is inclusive", t_end_inclusive),
             ("start date in the future", t_start_in_future), ("DST spring-forward day is 23 h", t_dst_spring_day_is_23h),
             ("DST fall-back day is 25 h", t_dst_fall_day_is_25h), ("DST gap (02:30 missing) fires at 03:30", t_dst_gap_shifts_forward),
             ("DST overlap (01:30 twice) fires the first", t_dst_overlap_first), ("time-zone change: follows the phone, stays 08:00 local", t_follows_device_zone),
             ("pinned time zone ignores the phone", t_pinned_zone_ignores_device), ("exhausted schedule returns nothing", t_never_again)]:
    check("calc: " + n, f)

# ======================================================================== golden vectors for the Kotlin tests and CalcCheck.java
def vectors():
    cases = []
    def add(name, s, device, after): cases.append(dict(name=name, schedule=s, device=device, after=after, expected=next_after(s, after, device)))
    for dev in (NBO, NY, LON, "Australia/Lord_Howe", "Asia/Kolkata", "America/St_Johns"):
        for after in (utc(2026, 3, 7, 20), utc(2026, 3, 8, 6, 59), utc(2026, 10, 31, 23), utc(2026, 11, 1, 5, 0), utc(2026, 11, 29, 12), utc(2027, 3, 14, 6)):
            add("daily-08:00 %s %s" % (dev, iso(after)), sched(h=8, start="2026-01-01"), dev, after)
            add("daily-02:30 %s %s" % (dev, iso(after)), sched(h=2, m=30, start="2026-01-01"), dev, after)
            add("weekly-MonWedFri-23:45 %s %s" % (dev, iso(after)), sched(type="WEEKLY", days=[1, 3, 5], h=23, m=45, start="2026-02-02"), dev, after)
            add("every-2w-Sun %s %s" % (dev, iso(after)), sched(type="WEEKLY", days=[7], every=2, h=9, start="2026-02-01"), dev, after)
            add("custom-90min %s %s" % (dev, iso(after)), sched(type="CUSTOM", unit="MINUTES", every=90, h=6, start="2026-03-01"), dev, after)
            add("custom-5d %s %s" % (dev, iso(after)), sched(type="CUSTOM", unit="DAYS", every=5, h=12, start="2026-01-03"), dev, after)
            add("once-fall-overlap %s %s" % (dev, iso(after)), sched(type="ONCE", h=1, m=30, start="2026-11-01"), dev, after)
            add("pinned-NY-daily %s %s" % (dev, iso(after)), sched(h=7, m=15, zone=NY, start="2026-01-01"), dev, after)
            add("ended-daily %s %s" % (dev, iso(after)), sched(h=8, start="2026-01-01", end="2026-11-01"), dev, after)
    return cases

V = vectors()
check("vectors: generated %d cases (reference is deterministic)" % len(V), lambda: None if len(V) > 300 else (_ for _ in ()).throw(AssertionError("too few")))
json.dump(V, open(os.path.join(OUT, "calc_vectors.json"), "w"))
def tsv(c):
    s = c["schedule"]
    return "\t".join(str(x) for x in [s["type"], s["h"], s["m"], ",".join(map(str, s["days"])) or "-", s["every"], s["unit"], s["start"] or "-", s["end"] or "-", s["zone"] or "-", s["created"], c["device"], c["after"], "-" if c["expected"] is None else c["expected"]])
open(os.path.join(OUT, "calc_vectors.tsv"), "w").write("\n".join(tsv(c) for c in V) + "\n")

# ======================================================================== runner scenarios
H = 3600 * MS
def world(flows=("f1",), **sk):
    s = sched(**sk); s["next"] = next_after(s, utc(2026, 11, 29, 0), NBO)
    p = Ports({"s1": s}, {f: dict(name="Flow " + f) for f in flows}, zone=NBO, now=s["next"])
    return p, s

def t_success():
    p, s = world(); occ = s["next"]
    r = handle(p, "s1", "DUE", occ, 0); st = p.store["s1"]
    assert r[:2] == ("ran", "SUCCESS") and len(p.executions) == 1 and st["last"] == "SUCCESS" and st["handled"] == occ
    assert st["next"] == next_after(st, occ, NBO) and p.plans["s1"]["at"] == st["next"] and p.plans["s1"]["kind"] == "DUE"
    assert p.records[0]["result"] == "SUCCESS" and p.notes == []
check("runner: success records, advances and plans the next run", t_success)

def t_duplicate():
    p, s = world(); occ = s["next"]
    handle(p, "s1", "DUE", occ, 0); r2 = handle(p, "s1", "DUE", occ, 0)
    assert r2 == ("skipped", "duplicate") and len(p.executions) == 1
check("runner: the same occurrence never runs twice", t_duplicate)

def t_lock():
    p, s = world(); p.locks.add("s1")
    assert handle(p, "s1", "DUE", s["next"], 0) == ("skipped", "locked") and p.executions == []
check("runner: a schedule already running is not started again", t_lock)

def t_disabled():
    p, s = world(enabled=False); r = handle(p, "s1", "DUE", s["next"], 0)
    assert r == ("skipped", "inactive") and p.executions == [] and "s1" not in p.plans
check("runner: a disabled schedule does not run and its job is cancelled", t_disabled)

def t_missing_flow():
    p, s = world(flows=()); r = handle(p, "s1", "DUE", s["next"], 0); st = p.store["s1"]
    assert p.executions == [] and st["paused"] and st["next"] is None and "s1" not in p.plans and p.notes == ["PAUSED"] and r[1] == "FAILED"
check("runner: a deleted flow pauses the schedule and tells the user", t_missing_flow)

def t_preflight_permanent():
    p, s = world(); p.pre = ("fail", "Accessibility Engine is off", False); handle(p, "s1", "DUE", s["next"], 0); st = p.store["s1"]
    assert p.executions == [] and st["fails"] == 1 and st["retryAt"] is None and st["next"] and p.notes == ["FAILURE"]
check("runner: a missing permission fails clearly, without retrying", t_preflight_permanent)

def t_preflight_transient_retries():
    p, s = world(); p.pre = ("fail", "service not connected yet", True); handle(p, "s1", "DUE", s["next"], 0); st = p.store["s1"]
    assert st["retryAt"] == p.t + 5 * 60 * MS and st["attempt"] == 1 and p.plans["s1"]["kind"] == "RETRY" and p.notes == []
check("runner: a transient problem is retried after the delay", t_preflight_transient_retries)

def t_retry_bounded():
    p, s = world(fail=dict(retries=2, delay=5, pause=0, nf=True, ns=False)); p.exec_results = [(False, "boom")] * 10; occ = s["next"]; runs = 0
    r = handle(p, "s1", "DUE", occ, 0)
    while "s1" in p.plans and p.plans["s1"]["kind"] == "RETRY" and runs < 20:
        pl = p.plans["s1"]; p.t = pl["at"]; handle(p, "s1", "RETRY", pl["occ"], pl["attempt"]); runs += 1
    st = p.store["s1"]
    assert len(p.executions) == 3, "1 try + 2 retries, got %d" % len(p.executions)
    assert st["fails"] == 1 and st["attempt"] == 0 and p.plans["s1"]["kind"] == "DUE" and p.notes == ["FAILURE"]
    assert [x["retry"] for x in p.records] == [0, 1, 2]
check("runner: retries are bounded (1 + maxRetries) and only the final failure notifies", t_retry_bounded)

def t_retry_then_success():
    p, s = world(); p.exec_results = [(False, "boom"), (True, "ok")]; occ = s["next"]
    handle(p, "s1", "DUE", occ, 0); pl = p.plans["s1"]; p.t = pl["at"]; handle(p, "s1", "RETRY", pl["occ"], pl["attempt"]); st = p.store["s1"]
    assert st["last"] == "SUCCESS" and st["fails"] == 0 and st["handled"] == occ and p.notes == []
check("runner: a retry that succeeds clears the failure", t_retry_then_success)

def t_pause_after_failures():
    p, s = world(fail=dict(retries=0, delay=5, pause=3, nf=True, ns=False)); p.exec_results = [(False, "boom")] * 10
    for i in range(3):
        st = p.store["s1"]; occ = st["next"]; p.t = occ; handle(p, "s1", "DUE", occ, 0)
    st = p.store["s1"]
    assert st["paused"] and st["next"] is None and "s1" not in p.plans and p.notes == ["FAILURE", "FAILURE", "PAUSED"] and len(p.executions) == 3
    assert handle(p, "s1", "DUE", 1, 0) == ("skipped", "inactive") and len(p.executions) == 3
check("runner: pauses after N failed runs in a row, and a paused schedule stays quiet", t_pause_after_failures)

def t_success_resets_failures():
    p, s = world(fail=dict(retries=0, delay=5, pause=3, nf=True, ns=False)); p.exec_results = [(False, "x"), (False, "x"), (True, "ok"), (False, "x")]
    for i in range(4):
        st = p.store["s1"]; occ = st["next"]; p.t = occ; handle(p, "s1", "DUE", occ, 0)
    st = p.store["s1"]; assert not st.get("paused") and st["fails"] == 1
check("runner: a success in between resets the failure count (no pause)", t_success_resets_failures)

def t_conditions_wait_then_run():
    p, s = world(); occ = s["next"]; p.unmet_list = ["the phone is not charging"]
    r = handle(p, "s1", "DUE", occ, 0); st = p.store["s1"]
    assert r[0] == "deferred" and p.executions == [] and st["waiting"] and p.plans["s1"]["at"] == p.t + 5 * 60 * MS and st.get("fails", 0) == 0 and p.records == []
    p.t += 5 * 60 * MS; p.unmet_list = []; pl = p.plans["s1"]; r = handle(p, "s1", pl["kind"], pl["occ"], pl["attempt"])
    assert r[:2] == ("ran", "SUCCESS") and len(p.executions) == 1 and p.store["s1"]["waiting"] is None
check("runner: unmet conditions make the run wait (not fail), then it runs when met", t_conditions_wait_then_run)

def t_conditions_never_met_is_missed():
    p, s = world(grace=15); occ = s["next"]; p.unmet_list = ["no network"]; handle(p, "s1", "DUE", occ, 0)
    for _ in range(10):
        pl = p.plans["s1"]
        if pl["kind"] != "RETRY": break
        p.t = pl["at"]; handle(p, "s1", "RETRY", pl["occ"], pl["attempt"])
    st = p.store["s1"]
    assert p.executions == [] and st["last"] == "MISSED" and st["handled"] == occ and p.plans["s1"]["kind"] == "DUE" and p.notes == ["MISSED"]
check("runner: conditions never met within the grace time are recorded as missed, never silently dropped", t_conditions_never_met_is_missed)

def t_busy_defers():
    p, s = world(); p.busy = True; r = handle(p, "s1", "DUE", s["next"], 0)
    assert r[0] == "deferred" and p.store["s1"]["waiting"] == "another flow is running" and p.store["s1"].get("fails", 0) == 0
check("runner: another flow running defers the run, it does not count as a failure", t_busy_defers)

def t_late_within_grace_runs():
    p, s = world(grace=60); occ = s["next"]; p.t = occ + 40 * 60 * MS; r = handle(p, "s1", "DUE", occ, 0)
    assert r[:2] == ("ran", "SUCCESS")
check("runner: a run that is late but within the grace time still runs", t_late_within_grace_runs)

def t_late_beyond_grace_missed():
    p, s = world(grace=60); occ = s["next"]; p.t = occ + 3 * H; r = handle(p, "s1", "DUE", occ, 0); st = p.store["s1"]
    assert r[:2] == ("ran", "MISSED") and p.executions == [] and st["next"] > p.t and st["handled"] == occ
check("runner: a run later than the grace time is recorded as missed and the next one is planned", t_late_beyond_grace_missed)

def t_once_completes():
    p, s = world(type="ONCE", start="2026-11-29"); occ = s["next"]; handle(p, "s1", "DUE", occ, 0); st = p.store["s1"]
    assert st["done"] and st["next"] is None and "s1" not in p.plans
check("runner: a one-time schedule completes and leaves nothing planned", t_once_completes)

def t_manual_leaves_plan():
    p, s = world(); nxt = s["next"]; plan_before = None; p.plan(s); plan_before = dict(p.plans["s1"])
    p.exec_results = [(True, "ok")]; handle(p, "s1", "MANUAL", p.t, 0); st = p.store["s1"]
    assert st["next"] == nxt and p.plans["s1"] == plan_before and st["last"] == "SUCCESS"
check("runner: Run now records a result but never moves the plan", t_manual_leaves_plan)

def t_manual_success_resets():
    p, s = world(); s["fails"] = 2; p.save(s); handle(p, "s1", "MANUAL", p.t, 0)
    assert p.store["s1"]["fails"] == 0
check("runner: a successful manual retry clears the failure count", t_manual_success_resets)

def t_recover():
    p, s = world(); nxt = s["next"]
    p.t = nxt - 3 * H; p.store["s1"]["next"] = nxt + 10 * H; recover(p, ["s1"])          # not due: recomputed from now (clock/zone fix)
    assert p.store["s1"]["next"] == nxt and p.plans["s1"]["at"] == nxt
    p.t = nxt + H; recover(p, ["s1"]); assert p.plans["s1"]["at"] == nxt                  # overdue: planned for immediately, the job decides
    recover(p, ["s1"]); recover(p, ["s1"]); assert len(p.plans) == 1                      # idempotent: never a second job
check("runner: recovery re-plans, keeps one job per schedule and leaves overdue ones for the job to decide", t_recover)

def t_recover_timezone():
    p, s = world(); p.zone = LON; p.t = utc(2026, 11, 29, 1); recover(p, ["s1"])
    assert p.store["s1"]["next"] == utc(2026, 11, 29, 8) and p.plans["s1"]["at"] == utc(2026, 11, 29, 8)
check("runner: after a time-zone change recovery moves the next run to 08:00 local", t_recover_timezone)

def t_recover_inactive():
    p, s = world(enabled=False); p.plans["s1"] = dict(at=1, kind="DUE", occ=1, attempt=0); recover(p, ["s1"])
    assert "s1" not in p.plans
check("runner: recovery cancels the job of a disabled schedule", t_recover_inactive)

def t_recover_waiting_retry_kept():
    p, s = world(); occ = s["next"]; p.unmet_list = ["x"]; handle(p, "s1", "DUE", occ, 0); before = dict(p.plans["s1"]); p.t += 60 * MS; recover(p, ["s1"])
    assert p.plans["s1"] == before
check("runner: recovery keeps a waiting retry as it is", t_recover_waiting_retry_kept)

def t_no_infinite_loop():
    p, s = world(fail=dict(retries=3, delay=1, pause=0, nf=False, ns=False)); p.exec_results = [(False, "x")] * 1000; steps = 0
    handle(p, "s1", "DUE", s["next"], 0)
    while steps < 500:
        pl = p.plans.get("s1")
        if not pl: break
        p.t = pl["at"]; handle(p, "s1", pl["kind"], pl["occ"], pl["attempt"]); steps += 1
        if p.store["s1"].get("fails", 0) >= 3: break
    assert steps < 500, "kept going"
    per_occurrence = len(p.executions) / max(1, p.store["s1"].get("fails", 1))
    assert per_occurrence <= 4, "at most 1 + retries per occurrence, got %s" % per_occurrence
check("runner: an always-failing flow never loops: at most 1 + retries per occurrence", t_no_infinite_loop)

ok = sum(1 for r in results if r[1])
for n, good, why in results: print(("PASS  " if good else "FAIL  ") + n + ("" if good else "   <-- " + why))
print("\n%d/%d passed" % (ok, len(results)))
sys.exit(0 if ok == len(results) else 1)
