"""
Reference model of the notification matcher and dispatcher (NotifMatcher.kt, NotifDispatcher.kt).
Not the app code: it restates the same rules so they can be run here, and writes the golden vectors the Kotlin tests and
MatcherCheck.java replay. Standard library only.
"""
import re

MS = 1000
MAX_FIELD, MAX_TERM = 2000, 200


def glob(pattern, value, cs):
    p = pattern if cs else pattern.lower()
    v = value if cs else value.lower()
    pi = vi = 0; star = -1; mark = 0
    while vi < len(v):
        if pi < len(p) and p[pi] == '*': star = pi; pi += 1; mark = vi
        elif pi < len(p) and (p[pi] == '?' or p[pi] == v[vi]): pi += 1; vi += 1
        elif star >= 0: pi = star + 1; mark += 1; vi = mark
        else: return False
    while pi < len(p) and p[pi] == '*': pi += 1
    return pi == len(p)


def term_matches(op, term, value, cs):
    a, b = (value, term) if cs else (value.lower(), term.lower())
    if op == "CONTAINS": return b in a
    if op == "EQUALS": return a == b
    if op == "STARTS_WITH": return a.startswith(b)
    if op == "ENDS_WITH": return a.endswith(b)
    if op == "PATTERN": return glob(term, value, cs)
    return False


def cond_matches(c, e):
    terms = [t[:MAX_TERM] for t in c["terms"] if t[:MAX_TERM]]
    if not terms: return False
    vals = {"TITLE": [e.get("title")], "TEXT": [e.get("text")], "EITHER": [e.get("title"), e.get("text")]}[c["field"]]
    vals = [v[:MAX_FIELD] for v in vals if v and v.strip()]
    if not vals: return False
    f = any if c.get("mode", "ANY") == "ANY" else all
    # "ANY terms" or "ALL terms" must be satisfied by one value (title or text), as in the Kotlin code
    return any((f)(term_matches(c["op"], t, v, c.get("cs", False)) for t in terms) for v in vals)


def rule_matches(r, e):
    if r["apps"] and e["pkg"] not in r["apps"]: return False
    if not r["conds"]: return True
    f = all if r.get("comb", "ALL") == "ALL" else any
    return f(cond_matches(c, e) for c in r["conds"])


def C(field="EITHER", op="CONTAINS", terms=(), mode="ANY", cs=False): return dict(field=field, op=op, terms=list(terms), mode=mode, cs=cs)
def R(**kw):
    base = dict(id="r1", name="Rule", enabled=True, pri=3, apps=[], conds=[], comb="ALL", flow="f1", cool=60, max=20, ongoing=False, lower=False,
                wait=0, dismiss=False, created=0, paused=None, last=0)
    base.update(kw); return base
def E(**kw):
    base = dict(pkg="com.chat", key="k1", id=1, tag=None, title="Hello", text="World", post=0, ongoing=False, summary=False, clearable=True)
    base.update(kw); return base


# ================================================================================ dispatcher model
DUP, QUIET, BREAKER_N, BREAKER_W, GLOBAL, SUPP_EVERY = 120 * MS, 30 * MS, 8, 600 * MS, 10, 60 * MS


class Ports:
    def __init__(self, rules, flows=None, approved=("com.chat", "com.mail"), now=1_000_000):
        self.t = now; self.rules = {r["id"]: dict(r) for r in rules}; self.flows = flows if flows is not None else {"f1": dict(name="Flow 1", ui=False), "f2": dict(name="Flow 2", ui=False)}
        self.approved = set(approved); self.engine_on = True; self.screen = True; self.pre = None; self.results = []; self.records = []
        self.paused_notes = []; self.executions = []; self.dismissed = []; self.hook = None; self.self_pkg = "com.avoenix.app"; self.n = 0
    def exec(self, fid):
        self.executions.append((self.t, fid))
        if self.hook: h, self.hook = self.hook, None; h()
        return self.results.pop(0) if self.results else (True, "ok")


class Dispatcher:
    def __init__(self, p):
        self.p = p; self.seen = {}; self.fires = {}; self.gfires = []; self.qrule = {}; self.qflow = {}; self.lastsupp = {}; self.supp = {}; self.pending = {}; self.running = False

    def reset(self): self.__init__(self.p)

    def rec(self, rule, pkg, flowname, result, detail): self.p.records.append(dict(rule=rule["id"], pkg=pkg, flow=flowname, result=result, detail=detail, time=self.p.t))

    def on_posted(self, e):
        p = self.p
        if not p.engine_on or e["pkg"] == p.self_pkg or e["summary"] or e["pkg"] not in p.approved: return
        cands = sorted([r for r in p.rules.values() if r["enabled"] and not r["paused"] and (not e["ongoing"] or r["ongoing"]) and rule_matches(r, e)], key=lambda r: (r["pri"], r["created"]))
        if not cands: return
        now = p.t; fp = (e["pkg"], e["id"], e["tag"], hash(e["title"] or ""), hash(e["text"] or ""))
        before = self.seen.get(fp); self.seen[fp] = now
        if before is not None and now - before < DUP: return
        for r in cands:
            owned = self.handle(r, e, now)
            if owned and not r["lower"]: break

    def refusal(self, r, now):
        own = self.fires.setdefault(r["id"], []); own[:] = [x for x in own if now - x <= 3_600_000]
        last = max(r["last"], own[-1] if own else 0)
        if last and now - last < r["cool"] * MS: return ("Cooldown", None)
        recent = sum(1 for x in own if now - x <= BREAKER_W)
        if recent >= BREAKER_N: return ("Loop protection", "Paused automatically: it fired %d times in 10 minutes" % recent)
        if len(own) >= r["max"]: return ("Hourly limit", None)
        self.gfires[:] = [x for x in self.gfires if now - x <= 60 * MS]
        if len(self.gfires) >= GLOBAL: return ("Rate limit", None)
        if self.qrule.get(r["id"], 0) > now: return ("Quiet window (rule)", None)
        if r["flow"] and self.qflow.get(r["flow"], 0) > now: return ("Quiet window (flow)", None)
        if r["flow"] and self.running: return ("Another triggered flow is still running.", None)
        return None

    def stamp(self, r, now):
        self.fires.setdefault(r["id"], []).append(now); self.gfires.append(now); self.p.rules[r["id"]]["last"] = now

    def handle(self, r, e, now):
        p = self.p; fl = p.flows.get(r["flow"]) if r["flow"] else None; fname = fl["name"] if fl else (r["flow"] or "")
        ref = self.refusal(r, now)
        if ref is None and r["flow"]: self.running = True
        if ref is not None:
            if ref[1]: self.pause(r, ref[1], e["pkg"], fname)
            else: self.suppressed(r, e["pkg"], fname, ref[0], now)
            return True
        if not r["flow"]:
            self.stamp(r, now); d = "Matched. No flow is set, so it was only recorded."
            if r["dismiss"] and e["clearable"]: p.dismissed.append(e["key"]); d += " The notification was dismissed."
            self.rec(r, e["pkg"], "", "RECORDED", d); return True
        if fl is None:
            self.running = False; self.pause(r, "The flow this rule runs no longer exists.", e["pkg"], fname, failed=True); return True
        if fl["ui"] and not p.screen:
            self.running = False
            if r["wait"] > 0:
                self.pending[r["id"]] = dict(key=e["key"], pkg=e["pkg"], clearable=e["clearable"], exp=now + r["wait"] * 60 * MS)
                self.rec(r, e["pkg"], fl["name"], "WAITING", "locked, waiting")
            else: self.rec(r, e["pkg"], fl["name"], "SKIPPED", "locked")
            return True
        self.run_flow(r, fl, r["flow"], e["pkg"], e["key"], e["clearable"], now); return True

    def run_flow(self, r, fl, fid, pkg, key, clearable, now):
        p = self.p
        try:
            pre = p.pre
            if pre: self.stamp(r, now); self.rec(r, pkg, fl["name"], "FAILED", pre); return
            self.stamp(r, now)
            ok, detail = p.exec(fid)
            if ok == "busy": busy = True
            else: busy = False
            end = p.t; self.qrule[r["id"]] = end + QUIET; self.qflow[fid] = end + QUIET
            if busy: self.rec(r, pkg, fl["name"], "SKIPPED", "busy")
            elif ok:
                if r["dismiss"] and clearable: p.dismissed.append(key)
                self.rec(r, pkg, fl["name"], "SUCCESS", detail)
            else: self.rec(r, pkg, fl["name"], "FAILED", detail)
        finally: self.running = False

    def on_unlocked(self):
        p = self.p; now = p.t; due = list(self.pending.items()); self.pending.clear()
        for rid, w in due:
            r = p.rules.get(rid); fl = p.flows.get(r["flow"]) if r else None
            if not r or r["paused"] or not r["enabled"] or not fl: continue
            if now > w["exp"]: self.rec(r, w["pkg"], fl["name"], "SKIPPED", "Expired"); continue
            ref = self.refusal(r, now)
            if ref is None: self.running = True
            if ref is not None:
                if ref[1] is None: self.suppressed(r, w["pkg"], fl["name"], ref[0], now)
                continue
            self.run_flow(r, fl, r["flow"], w["pkg"], w["key"], w["clearable"], now)

    def sweep(self):
        p = self.p; now = p.t
        for rid in [k for k, w in self.pending.items() if now > w["exp"]]:
            w = self.pending.pop(rid); r = p.rules[rid]; self.rec(r, w["pkg"], "", "SKIPPED", "Expired")

    def pause(self, r, reason, pkg, fname, failed=False):
        self.p.rules[r["id"]]["paused"] = reason; self.rec(r, pkg, fname, "FAILED" if failed else "SUPPRESSED", reason); self.p.paused_notes.append(r["id"])

    def suppressed(self, r, pkg, fname, reason, now):
        last = self.lastsupp.get(r["id"], 0)
        if last and now - last < SUPP_EVERY: self.supp[r["id"]] = self.supp.get(r["id"], 0) + 1; return
        more = self.supp.pop(r["id"], 0); self.lastsupp[r["id"]] = now
        self.rec(r, pkg, fname, "SUPPRESSED", reason + (" (+%d)" % more if more else ""))
