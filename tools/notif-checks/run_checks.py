import json, os, sys, itertools
sys.path.insert(0, os.path.dirname(__file__))
from notif_reference import *

OUT = os.path.join(os.path.dirname(__file__), "..", "..", "app", "src", "test", "resources", "notif")
results = []
def check(name, fn):
    try: fn(); results.append((name, True, ""))
    except AssertionError as e: results.append((name, False, "assertion: %s" % e))
    except Exception as e: results.append((name, False, "%s: %s" % (type(e).__name__, e)))

def M(rule, **ev): return rule_matches(rule, E(**ev))

# ============================================================== matcher, expectations written by hand
def t_title(): r = R(conds=[C("TITLE", "CONTAINS", ["invoice"])]); assert M(r, title="New Invoice #42") and not M(r, title="Hello", text="invoice")
def t_text(): r = R(conds=[C("TEXT", "CONTAINS", ["invoice"])]); assert M(r, text="your invoice is ready") and not M(r, title="invoice", text="nothing")
def t_either(): r = R(conds=[C("EITHER", "CONTAINS", ["invoice"])]); assert M(r, title="invoice") and M(r, text="an invoice") and not M(r, title="a", text="b")
def t_case(): assert M(R(conds=[C(terms=["OTP"])]), text="your otp is 1234") and not M(R(conds=[C(terms=["OTP"], cs=True)]), text="your otp is 1234")
def t_exact(): r = R(conds=[C("TITLE", "EQUALS", ["Bank"])]); assert M(r, title="bank") and not M(r, title="Bank alert")
def t_starts_ends():
    assert M(R(conds=[C("TEXT", "STARTS_WITH", ["Your code"])]), text="your code is 5") and not M(R(conds=[C("TEXT", "STARTS_WITH", ["code"])]), text="your code is 5")
    assert M(R(conds=[C("TEXT", "ENDS_WITH", ["is 5"])]), text="your code is 5") and not M(R(conds=[C("TEXT", "ENDS_WITH", ["is 6"])]), text="your code is 5")
def t_any_all():
    assert M(R(conds=[C(terms=["urgent", "asap"], mode="ANY")]), text="please reply asap") and not M(R(conds=[C(terms=["urgent", "asap"], mode="ALL")]), text="please reply asap")
    assert M(R(conds=[C(terms=["urgent", "asap"], mode="ALL")]), text="urgent: reply asap")
def t_and_or():
    cs = [C("TITLE", "CONTAINS", ["bank"]), C("TEXT", "CONTAINS", ["otp"])]
    assert M(R(conds=cs, comb="ALL"), title="Bank", text="OTP 1") and not M(R(conds=cs, comb="ALL"), title="Bank", text="hi")
    assert M(R(conds=cs, comb="ANY"), title="Bank", text="hi") and not M(R(conds=cs, comb="ANY"), title="x", text="y")
def t_glob():
    r = R(conds=[C("TEXT", "PATTERN", ["code ?????"])]); assert M(r, text="CODE 12345") and not M(r, text="code 1234")
    r = R(conds=[C("TEXT", "PATTERN", ["*invoice*"])]); assert M(r, text="the invoice arrived") and M(r, text="invoice") and not M(r, text="receipt")
    r = R(conds=[C("TEXT", "PATTERN", ["a*b*c"])]); assert M(r, text="a-b-c") and M(r, text="abc") and not M(r, text="acb")
    assert glob("*", "anything*here", False) and glob("a*", "a*", False)       # a literal * in the notification is just text
def t_glob_is_bounded():
    import time
    t0 = time.time(); assert not glob("*a" * 99 + "*b", "a" * 2000, False); dt = time.time() - t0
    assert dt < 2.0, "pathological pattern took %.2fs" % dt
def t_app_filter(): r = R(apps=["com.mail"], conds=[C(terms=["hello"])]); assert not M(r, pkg="com.chat") and M(r, pkg="com.mail")
def t_missing_content():
    r = R(conds=[C("TEXT", "CONTAINS", ["x"])]); assert not M(r, text=None) and not M(r, text="") and not M(r, text="   ")
    r2 = R(conds=[C("EITHER", "CONTAINS", ["x"])]); assert not M(r2, title=None, text=None)
    assert not M(R(conds=[C(terms=[""])]), text="x") and not M(R(conds=[C(terms=[])]), text="x")
def t_no_conditions(): assert M(R(apps=["com.chat"], conds=[]), title=None, text=None)
def t_unicode(): assert M(R(conds=[C("TEXT", "CONTAINS", ["café"])]), text="Un CAFÉ s'il vous plaît")
def t_long_field():
    r = R(conds=[C("TEXT", "CONTAINS", ["needle"])]); assert not M(r, text="x" * 5000 + "needle") and M(r, text="x" * 100 + "needle")
for n, f in [("title only", t_title), ("text only", t_text), ("title or text", t_either), ("case sensitivity", t_case), ("exact match", t_exact), ("starts/ends with", t_starts_ends),
             ("several terms: any / all", t_any_all), ("AND / OR across conditions", t_and_or), ("pattern with * and ?", t_glob), ("a pathological pattern stays fast", t_glob_is_bounded),
             ("app filter", t_app_filter), ("missing, blank and redacted content never matches", t_missing_content), ("no conditions + an app matches anything", t_no_conditions),
             ("accented letters ignore case", t_unicode), ("fields are capped before matching", t_long_field)]:
    check("matcher: " + n, f)

# ============================================================== golden vectors
words = ["invoice", "OTP", "code", "Café", "urgent", "bank", "new message", "123456"]
fields = ["TITLE", "TEXT", "EITHER"]; ops = ["CONTAINS", "EQUALS", "STARTS_WITH", "ENDS_WITH"]
texts = [None, "", "  ", "Your invoice is ready", "OTP 123456", "invoice", "Bank", "bank alert: code 998877", "CAFÉ au lait", "new message from Ann", "urgent", "x" * 30]
cases = []
for fld, op, term, ti, te in itertools.product(fields, ops, ["invoice", "otp", "Bank", "café"], texts[:6], texts[3:10]):
    for cs in (False, True):
        r = R(conds=[C(fld, op, [term], cs=cs)]); e = E(title=ti, text=te); cases.append(dict(rule=r, event=e, expected=rule_matches(r, e)))
for pat, val in [("code ?????", "CODE 12345"), ("*invoice*", "an invoice here"), ("a*b*c", "a-b-c"), ("a*b*c", "acb"), ("*", ""), ("?", "x"), ("??", "x"), ("abc*", "ABCdef")]:
    for cs in (False, True):
        r = R(conds=[C("TEXT", "PATTERN", [pat], cs=cs)]); e = E(text=val); cases.append(dict(rule=r, event=e, expected=rule_matches(r, e)))
json.dump(cases, open(os.path.join(OUT, "matcher_vectors.json"), "w"))
def nz(x): return "\u0001" if x is None else x
with open(os.path.join(OUT, "matcher_vectors.tsv"), "w") as f:
    for c in cases:
        cd = c["rule"]["conds"][0]
        f.write("\t".join([cd["field"], cd["op"], "\u001f".join(cd["terms"]), cd["mode"], "1" if cd["cs"] else "0", nz(c["event"]["title"]), nz(c["event"]["text"]), "1" if c["expected"] else "0"]) + "\n")
check("vectors: %d matcher cases generated" % len(cases), lambda: None if len(cases) > 1000 else (_ for _ in ()).throw(AssertionError("too few")))

# ============================================================== dispatcher scenarios
def world(rule=None, rules=None, **kw):
    rs = rules or [rule or R(conds=[C(terms=["invoice"])])]
    p = Ports(rs, **kw); return p, Dispatcher(p)
def inv(**kw): return E(title="Invoice", text="Your invoice is ready", **kw)

def t_runs_flow():
    p, d = world(); d.on_posted(inv())
    assert len(p.executions) == 1 and p.records[0]["result"] == "SUCCESS" and p.rules["r1"]["last"] == p.t
check("dispatcher: a match runs the flow and records success", t_runs_flow)
def t_unapproved_ignored(): p, d = world(); d.on_posted(inv(pkg="com.evil")); assert p.executions == [] and p.records == []
check("dispatcher: apps that were not approved are ignored, not even recorded", t_unapproved_ignored)
def t_self_ignored(): p, d = world(); d.on_posted(inv(pkg="com.avoenix.app")); assert p.executions == [] and p.records == []
check("dispatcher: Avoenix's own notifications are always ignored", t_self_ignored)
def t_engine_off(): p, d = world(); p.engine_on = False; d.on_posted(inv()); assert p.executions == [] and p.records == []
check("dispatcher: with the Notification Engine off nothing is processed", t_engine_off)
def t_summary_ongoing():
    p, d = world(); d.on_posted(inv(summary=True)); d.on_posted(inv(ongoing=True, key="k2", id=2)); assert p.executions == []
    p2, d2 = world(R(conds=[C(terms=["invoice"])], ongoing=True)); d2.on_posted(inv(ongoing=True)); assert len(p2.executions) == 1
check("dispatcher: group summaries and ongoing notifications are skipped unless the rule includes ongoing", t_summary_ongoing)
def t_no_match(): p, d = world(); d.on_posted(E(title="Hi", text="there")); assert p.executions == [] and p.records == []
check("dispatcher: a notification that matches nothing leaves no trace", t_no_match)
def t_duplicate():
    p, d = world(R(conds=[C(terms=["invoice"])], cool=5)); d.on_posted(inv()); p.t += 10 * MS; d.on_posted(inv())
    assert len(p.executions) == 1, "identical repost within 2 minutes must be ignored"
    p.t += 3 * 60 * MS; d.on_posted(inv()); assert len(p.executions) == 2
check("dispatcher: an identical repost is ignored for 2 minutes, then counts again", t_duplicate)
def t_cooldown():
    p, d = world(R(conds=[C(terms=["invoice"])], cool=60)); d.on_posted(inv()); p.t += 20 * MS; d.on_posted(inv(id=2, key="k2")); assert len(p.executions) == 1
    assert p.records[-1]["result"] == "SUPPRESSED" and "Cooldown" in p.records[-1]["detail"]
    p.t += 100 * MS; d.on_posted(inv(id=3, key="k3")); assert len(p.executions) == 2
check("dispatcher: cooldown holds back repeats, then lets the next one through", t_cooldown)
def t_hourly():
    p, d = world(R(conds=[C(terms=["invoice"])], cool=5, max=3)); n = 0
    for i in range(8):
        p.t += 40 * 1000 * 6; d.on_posted(inv(id=100 + i, key="k%d" % i)); n += 1   # 4 min apart, spaced beyond cooldown and quiet window
    assert len(p.executions) == 3 and not p.rules["r1"]["paused"], "hourly cap of 3, got %d" % len(p.executions)
check("dispatcher: the hourly limit caps how often a rule fires", t_hourly)
def t_global_rate():
    rs = [R(id="r%d" % i, conds=[C(terms=["invoice"])], flow=None, cool=5) for i in range(1)]
    p, d = world(rules=[R(id="a", conds=[C(terms=["x"])], flow=None, cool=5)]); fired = 0
    for i in range(30): d.on_posted(E(title="x", text="x", id=i, key="k%d" % i)); p.t += 1000
    rec = sum(1 for r in p.records if r["result"] == "RECORDED"); assert rec <= GLOBAL + 1, "global cap, got %d" % rec
check("dispatcher: a global rate limit stops a flood across rules", t_global_rate)
def t_rapid():
    p, d = world(R(conds=[C(terms=["invoice"])], cool=60))
    for i in range(50): d.on_posted(inv(id=i, key="k%d" % i)); p.t += 20
    assert len(p.executions) == 1, "50 rapid notifications, got %d runs" % len(p.executions)
    assert sum(1 for r in p.records if r["result"] == "SUPPRESSED") <= 2, "suppressed entries must be coalesced"
check("dispatcher: 50 notifications in a second start the flow once and do not flood the history", t_rapid)
def t_concurrent():
    p, d = world(rules=[R(id="a", conds=[C(terms=["invoice"])], flow="f1", cool=5), R(id="b", conds=[C(terms=["receipt"])], flow="f2", cool=5)])
    p.hook = lambda: d.on_posted(E(title="Receipt", text="receipt", id=9, key="k9"))     # a second notification arrives while the first flow is running
    d.on_posted(inv()); assert len(p.executions) == 1 and any("still running" in r["detail"] for r in p.records)
check("dispatcher: a second flow is not started while one triggered flow is running", t_concurrent)
def t_loop_quiet():
    p, d = world(R(conds=[C(terms=["invoice"])], cool=5)); d.on_posted(inv()); p.t += 10 * MS; d.on_posted(inv(id=2, key="k2"))
    assert len(p.executions) == 1 and "Quiet" in p.records[-1]["detail"]
    p.t += 40 * MS; d.on_posted(inv(id=3, key="k3")); assert len(p.executions) == 2
check("dispatcher: loop prevention ignores the flow's own side effects for 30 s after it ends", t_loop_quiet)
def t_quiet_same_flow_other_rule():
    p, d = world(rules=[R(id="a", conds=[C(terms=["invoice"])], flow="f1", cool=5), R(id="b", conds=[C(terms=["receipt"])], flow="f1", cool=5)])
    d.on_posted(inv()); p.t += 5 * MS; d.on_posted(E(title="Receipt", text="receipt", id=5, key="k5"))
    assert len(p.executions) == 1
check("dispatcher: another rule that runs the same flow is quiet too", t_quiet_same_flow_other_rule)
def t_breaker():
    p, d = world(R(conds=[C(terms=["invoice"])], cool=5, max=200))
    for i in range(14):
        p.t += 61 * MS; d.on_posted(inv(id=200 + i, key="b%d" % i))          # a notification roughly every minute, non-stop: looks like a loop
    assert len(p.executions) == BREAKER_N and p.rules["r1"]["paused"] and p.paused_notes == ["r1"], "ran %d" % len(p.executions)
    n = len(p.executions); p.t += 61 * MS; d.on_posted(inv(id=999, key="z")); assert len(p.executions) == n, "a paused rule must stay quiet"
check("dispatcher: a rule firing %d times in 10 minutes is paused automatically and the user is told" % BREAKER_N, t_breaker)
def t_breaker_not_for_normal_use():
    p, d = world(R(conds=[C(terms=["invoice"])], cool=60))                    # default cooldown
    for i in range(7):
        p.t += 61 * MS; d.on_posted(inv(id=300 + i, key="n%d" % i))
    assert len(p.executions) == 7 and not p.rules["r1"]["paused"]
    p2, d2 = world(R(conds=[C(terms=["invoice"])], cool=60))
    for i in range(10):
        p2.t += 150 * MS; d2.on_posted(inv(id=400 + i, key="m%d" % i))        # every 2.5 minutes is ordinary, busy use
    assert len(p2.executions) == 10 and not p2.rules["r1"]["paused"]
check("dispatcher: ordinary busy use does not trip the loop breaker", t_breaker_not_for_normal_use)
def t_slow_loop_caught():
    p, d = world(R(conds=[C(terms=["invoice"])], cool=5, max=200))
    for i in range(12):
        p.t += 70 * MS; d.on_posted(inv(id=500 + i, key="s%d" % i))           # a reply arrives about a minute after each run
    assert p.rules["r1"]["paused"] and len(p.executions) <= BREAKER_N
check("dispatcher: a slow loop (a reply about a minute after each run) is caught", t_slow_loop_caught)
def t_missing_flow():
    p, d = world(R(conds=[C(terms=["invoice"])], flow="gone")); d.on_posted(inv())
    assert p.executions == [] and p.rules["r1"]["paused"] and p.records[0]["result"] == "FAILED" and p.paused_notes == ["r1"]
check("dispatcher: a rule pointing at a deleted flow is paused with a clear reason", t_missing_flow)
def t_preflight_fail():
    p, d = world(); p.pre = "The Accessibility Engine is off."; d.on_posted(inv())
    assert p.executions == [] and p.records[0]["result"] == "FAILED" and "Accessibility" in p.records[0]["detail"]
check("dispatcher: a missing permission is reported and nothing runs", t_preflight_fail)
def t_flow_failure():
    p, d = world(); p.results = [(False, "step 2 failed")]; d.on_posted(inv()); assert p.records[0]["result"] == "FAILED" and p.records[0]["detail"] == "step 2 failed"
check("dispatcher: a failed flow is recorded as failed", t_flow_failure)
def t_locked_skip():
    p, d = world(flows={"f1": dict(name="Flow 1", ui=True)}); p.screen = False; d.on_posted(inv()); assert p.executions == [] and p.records[0]["result"] == "SKIPPED"
check("dispatcher: a screen flow on a locked phone is skipped with a reason", t_locked_skip)
def t_locked_wait_then_run():
    p, d = world(R(conds=[C(terms=["invoice"])], wait=5), flows={"f1": dict(name="Flow 1", ui=True)}); p.screen = False; d.on_posted(inv())
    assert p.records[0]["result"] == "WAITING" and p.executions == [] and d.pending
    p.t += 2 * 60 * MS; p.screen = True; d.on_unlocked(); assert len(p.executions) == 1 and p.records[-1]["result"] == "SUCCESS" and not d.pending
check("dispatcher: waiting for unlock runs the flow once the phone is unlocked", t_locked_wait_then_run)
def t_locked_wait_expires():
    p, d = world(R(conds=[C(terms=["invoice"])], wait=5), flows={"f1": dict(name="Flow 1", ui=True)}); p.screen = False; d.on_posted(inv())
    p.t += 6 * 60 * MS; d.sweep(); p.screen = True; d.on_unlocked()
    assert p.executions == [] and p.records[-1]["result"] == "SKIPPED" and "Expired" in p.records[-1]["detail"]
check("dispatcher: a trigger that waited too long expires instead of running late", t_locked_wait_expires)
def t_priority():
    rs = [R(id="lo", pri=4, conds=[C(terms=["invoice"])], flow="f2", cool=5), R(id="hi", pri=1, conds=[C(terms=["invoice"])], flow="f1", cool=5)]
    p, d = world(rules=rs); d.on_posted(inv()); assert [x[1] for x in p.executions] == ["f1"]
    rs2 = [R(id="lo", pri=4, conds=[C(terms=["invoice"])], flow="f2", cool=5), R(id="hi", pri=1, conds=[C(terms=["invoice"])], flow="f1", cool=5, lower=True)]
    p2, d2 = world(rules=rs2); d2.on_posted(inv()); assert [x[1] for x in p2.executions] == ["f1", "f2"]
check("dispatcher: the highest priority rule handles it, unless it lets lower ones run too", t_priority)
def t_record_only():
    p, d = world(R(conds=[C(terms=["invoice"])], flow=None)); d.on_posted(inv()); assert p.executions == [] and p.records[0]["result"] == "RECORDED"
check("dispatcher: a rule without a flow only records the match", t_record_only)
def t_dismiss():
    p, d = world(R(conds=[C(terms=["invoice"])], dismiss=True)); d.on_posted(inv()); assert p.dismissed == ["k1"]
    p2, d2 = world(R(conds=[C(terms=["invoice"])], dismiss=True)); d2.on_posted(inv(clearable=False)); assert p2.dismissed == []
    p3, d3 = world(R(conds=[C(terms=["invoice"])], dismiss=True)); p3.results = [(False, "x")]; d3.on_posted(inv()); assert p3.dismissed == []
    p4, d4 = world(R(conds=[C(terms=["invoice"])])); d4.on_posted(inv()); assert p4.dismissed == [], "never dismissed unless configured"
check("dispatcher: dismiss only when configured, only if clearable, only after success", t_dismiss)
def t_restart():
    p, d = world(R(conds=[C(terms=["invoice"])], cool=600)); d.on_posted(inv()); stored = dict(p.rules["r1"])
    p2 = Ports([stored]); p2.t = p.t + 60 * MS; d2 = Dispatcher(p2); d2.on_posted(inv(id=7, key="k7"))
    assert p2.executions == [] and p2.records[-1]["result"] == "SUPPRESSED"
check("dispatcher: after an app restart the stored cooldown still holds", t_restart)
def t_privacy():
    p, d = world(); d.on_posted(E(title="SECRET-TITLE invoice", text="SECRET-BODY 4242")); blob = json.dumps(p.records)
    assert "SECRET" not in blob and "4242" not in blob and len(p.records) == 1
check("privacy: the history never contains notification text", t_privacy)
def t_reset():
    p, d = world(); d.on_posted(inv()); d.reset(); assert not d.seen and not d.fires and not d.pending
check("dispatcher: switching the engine off clears everything held in memory", t_reset)

ok = sum(1 for r in results if r[1])
for n, good, why in results: print(("PASS  " if good else "FAIL  ") + n + ("" if good else "   <-- " + why))
print("\n%d/%d passed" % (ok, len(results)))
sys.exit(0 if ok == len(results) else 1)
