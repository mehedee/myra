"""Discovery v2 reference implementation (spec.md). Python 3.9+, standard library only.

Usage:  python3 -I reference.py fixtures            # writes fixtures/cases.json
        python3 -I reference.py fixtures --check    # recomputes and compares with cases.json

Ports diff their output against cases.json. Arithmetic follows the spec's operation order, so
IEEE-754 doubles give the same values on Swift, Kotlin and C#.
"""
import json, math, os, sys
from datetime import datetime, timezone

# ---- constants (spec section numbers in brackets) ----
DISMISSAL_SECONDS = 18 * 3600                       # [2]
THUMB_WEIGHT = {"love": 3.0, "up": 2.0, "down": -2.0}  # [3]
FAMILY_WEIGHTS = [("genre", 0.45), ("keyword", 0.25), ("cast", 0.15), ("director", 0.15)]  # [3]
TOP_K = 3                                            # [3]
ESTIMATE = {"movie": 110, "series": 45}             # [4]
SIM_WEIGHTS = (0.35, 0.30, 0.15, 0.10)              # [6] genre, keyword, cast, director
TMDB_BONUS = 0.10                                    # [6]
ROW_LENGTH, MIN_ROW_ITEMS, GENRE_ROWS, SHORT_MINUTES = 20, 4, 5, 100  # [7]
SEED_MIN_SIM, MORE_LIKE_MIN_SIM, REASON_MIN_SIM = 0.20, 0.10, 0.30    # [6][7]
COMPLETE = 0.9                                       # [3]
DAY = 86400.0


def ts(s):
    return datetime.strptime(s, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc).timestamp()


def fnv_jitter(title_id, seed):  # [4] 0..999
    h = (0xcbf29ce484222325 ^ (seed & 0xFFFFFFFFFFFFFFFF)) & 0xFFFFFFFFFFFFFFFF
    for b in title_id.encode("utf-8"):
        h ^= b
        h = (h * 0x100000001b3) & 0xFFFFFFFFFFFFFFFF
    return h % 1000


def title_key(t):  # [8] lowercase, then code points
    return display(t).lower()


def display(t):
    return t["metadata"]["title"] if t["metadata"] else t["name"]


def cmp_key_tail(t, ctx):
    return (-weighted_rating(t), title_key(t), t["id"])


# ---- metadata helpers ----
def genres(t):
    return [] if not t["metadata"] else list(dict.fromkeys(g.strip().lower() for g in t["metadata"]["genres"]))


def features(t, fam):
    m = t["metadata"]
    if not m:
        return []
    if fam == "genre":
        return genres(t)
    if fam == "keyword":
        return list(dict.fromkeys(k["id"] for k in m["keywords"]))
    if fam == "cast":
        return list(dict.fromkeys(c["id"] for c in m["cast"][:8]))
    return list(dict.fromkeys(d["id"] for d in m["directors"]))


def weighted_rating(t):  # [8] existing formula; no metadata -> 0
    m = t["metadata"]
    if not m:
        return 0.0
    v = float(m["voteCount"])
    return (v * m["rating"] + 50 * 6.5) / (v + 50)


def runtime(t):  # [4]
    m = t["metadata"]
    if m and m.get("runtimeMinutes") and m["runtimeMinutes"] > 0:
        return m["runtimeMinutes"]
    return ESTIMATE[t["kind"]]


# ---- personal state [2][3] ----
class Ctx:
    def __init__(self, lib, per, jitter=False, seed=0):
        self.lib = lib
        self.by_id = {t["id"]: t for t in lib}
        self.now = ts(per["now"])
        self.jitter, self.seed = jitter, seed
        fb = per.get("recommendationFeedback") or {}
        liked, disliked = set(fb.get("liked", [])), set(fb.get("disliked", []))
        stars, thumbs = per.get("ratings") or {}, per.get("thumbs") or {}
        self.stars = stars
        self.thumb = {}
        for t in lib:
            i = t["id"]
            if i in thumbs:
                self.thumb[i] = thumbs[i]
            elif i in liked:
                self.thumb[i] = "up"
            elif i in disliked:
                self.thumb[i] = "down"
            elif i in stars:
                s = stars[i]
                self.thumb[i] = "down" if s <= 2 else ("up" if s == 4 else ("love" if s == 5 else None))
            else:
                self.thumb[i] = None
        self.dismissed = {i for i, d in fb.get("dismissed", {}).items() if self.now - ts(d) < DISMISSAL_SECONDS}
        latest = {}
        for h in per.get("history", []):
            if h["seconds"] > 0 and (h["titleId"] not in latest or ts(h["updated"]) > ts(latest[h["titleId"]]["updated"])):
                latest[h["titleId"]] = h
        self.latest = latest
        self.played = set(latest)
        completed = {i for i, h in latest.items() if h["duration"] > 0 and h["seconds"] / h["duration"] >= COMPLETE}
        self.watched = set(per.get("watched", [])) | completed
        self.resumable = {i for i, h in latest.items() if i not in completed}
        self.positive = {i for i in self.by_id if (i in self.watched or self.thumb[i] in ("up", "love"))
                         and self.thumb[i] != "down"}
        self.profile = taste_profile(self)
        self._ps = {}

    def excluded(self, t):
        i = t["id"]
        return i in self.watched or self.thumb[i] == "down" or i in self.dismissed


def taste_profile(ctx):  # [3]
    raw = {f: {} for f, _ in FAMILY_WEIGHTS}
    for t in ctx.lib:
        i = t["id"]
        w = 0.0
        if i in ctx.watched:
            w += 1.0
        if i in ctx.played:
            w += 0.5
        if ctx.thumb[i]:
            w += THUMB_WEIGHT[ctx.thumb[i]]
        if w == 0.0:
            continue
        for fam, _ in FAMILY_WEIGHTS:
            for f in features(t, fam):
                raw[fam][f] = raw[fam].get(f, 0.0) + w
    out = {}
    for fam, values in raw.items():
        m = max((abs(v) for v in values.values()), default=0.0)
        out[fam] = {} if m == 0 else {f: v / m for f, v in values.items()}
    return out


def family_affinity(ctx, t, fam):
    vals = sorted((ctx.profile[fam].get(f, 0.0) for f in features(t, fam)), reverse=True)[:TOP_K]
    if not vals:
        return 0.0
    s = 0.0
    for v in vals:
        s += v
    return s / len(vals)


def taste(ctx, t):  # [3] in -1..1
    s = 0.0
    for fam, w in FAMILY_WEIGHTS:
        s += w * family_affinity(ctx, t, fam)
    return s


# ---- similarity [6] ----
def jaccard(a, b):
    a, b = set(a), set(b)
    u = len(a | b)
    return 0.0 if u == 0 else len(a & b) / u


def overlap(a, b):
    a, b = set(a), set(b)
    return 0.0 if not a or not b else len(a & b) / min(len(a), len(b))


def similarity(a, b):
    if a["id"] == b["id"]:
        return 1.0
    wg, wk, wc, wd = SIM_WEIGHTS
    s = wg * jaccard(features(a, "genre"), features(b, "genre"))
    s += wk * jaccard(features(a, "keyword"), features(b, "keyword"))
    s += wc * overlap(features(a, "cast"), features(b, "cast"))
    s += wd * overlap(features(a, "director"), features(b, "director"))
    ma, mb = a["metadata"], b["metadata"]
    if ma and mb and a["kind"] == b["kind"] and (
            mb["tmdbId"] in ma["tmdbRecommendationIds"] or mb["tmdbId"] in ma["tmdbSimilarIds"]):
        s += TMDB_BONUS
    return min(s, 1.0)


def history_similarity(ctx, t):
    best = 0.0
    for p in sorted(ctx.positive):
        if p != t["id"]:
            best = max(best, similarity(ctx.by_id[p], t))
    return best


# ---- personal score [4] and match [5] ----
def recency(ctx, t):
    age = (ctx.now - ts(t["addedAt"])) / DAY
    return min(max(1.0 - age / 180.0, 0.0), 1.0)


def personal_score(ctx, t):
    if t["id"] in ctx._ps:
        return ctx._ps[t["id"]]
    s = 0.40 * ((taste(ctx, t) + 1.0) / 2.0)
    s += 0.30 * history_similarity(ctx, t)
    s += 0.20 * (weighted_rating(t) / 10.0)
    s += 0.10 * recency(ctx, t)
    if ctx.jitter:
        s += 0.05 * (fnv_jitter(t["id"], ctx.seed) / 1000.0)
    ctx._ps[t["id"]] = s
    return s


def match_percent(ctx, t):
    p = personal_score(ctx, t)
    x = min(max((p - 0.25) / 0.5, 0.0), 1.0)
    m = 50.0 + 49.0 * x
    return int(math.floor(m + 0.5))


def by_personal(ctx, titles):
    return sorted(titles, key=lambda t: (-personal_score(ctx, t),) + cmp_key_tail(t, ctx))


# ---- reasons [7] ----
def fmt1(x):
    return "%d.%d" % divmod(int(math.floor(x * 10 + 0.5)), 10)


def reason(ctx, t):
    best, best_s = None, 0.0
    for p in sorted(ctx.positive):
        if p == t["id"]:
            continue
        s = similarity(ctx.by_id[p], t)
        if s > best_s:
            best, best_s = p, s
    if best is not None and best_s >= REASON_MIN_SIM:
        verb = "liked" if ctx.thumb[best] in ("up", "love") else "watched"
        return "Because you %s %s" % (verb, display(ctx.by_id[best]))
    gs = [(ctx.profile["genre"].get(g, 0.0), g) for g in genres(t)]
    if gs:
        a, g = sorted(gs, key=lambda x: (-x[0], x[1]))[0]
        if a >= 0.5:
            return "You often watch %s" % g
    if t["metadata"] and weighted_rating(t) >= 7.5:
        return "Rated %s on TMDB" % fmt1(t["metadata"]["rating"])
    if ctx.now - ts(t["addedAt"]) < 14 * DAY:
        return "New in your library"
    return "Unwatched in your library"


# ---- rows [7] ----
def seeds(ctx):
    cands = []
    for i in ctx.by_id:
        if ctx.thumb[i] == "down":
            continue
        if i in ctx.watched or ctx.thumb[i] == "love":
            act = ts(ctx.latest[i]["updated"]) if i in ctx.latest else float("-inf")
            cands.append((act, i))
    cands.sort(key=lambda x: (-x[0], x[1]))
    return [i for _, i in cands[:3]]


def genre_display(ctx, key):
    for t in ctx.lib:
        if t["metadata"]:
            for g in t["metadata"]["genres"]:
                if g.strip().lower() == key:
                    return g.strip()
    return key


def rows(ctx, row_length=ROW_LENGTH, min_items=MIN_ROW_ITEMS):
    used, out = set(), []
    pool = [t for t in ctx.lib if not ctx.excluded(t)]

    def emit(rid, title, ordered):
        picked = [t["id"] for t in ordered if t["id"] not in used][:row_length]
        if len(picked) < min_items:
            return False
        used.update(picked)
        out.append({"id": rid, "title": title, "items": [{"id": i, "match": match_percent(ctx, ctx.by_id[i]),
                                                          "reason": reason(ctx, ctx.by_id[i])} for i in picked]})
        return True

    emit("topPicks", "Top Picks for You", by_personal(ctx, pool))
    for s in seeds(ctx):
        seed = ctx.by_id[s]
        cand = [t for t in pool if t["id"] != s and similarity(seed, t) >= SEED_MIN_SIM]
        cand.sort(key=lambda t: (-similarity(seed, t),) + cmp_key_tail(t, ctx))
        verb = "loved" if ctx.thumb[s] == "love" else "watched"
        emit("because:" + s, "Because you %s %s" % (verb, display(seed)), cand)
    shown = 0
    for a, g in sorted(((a, g) for g, a in ctx.profile["genre"].items() if a > 0), key=lambda x: (-x[0], x[1])):
        if shown == GENRE_ROWS:
            break
        cand = by_personal(ctx, [t for t in pool if g in genres(t)])
        if emit("genre:" + g, "%s for You" % genre_display(ctx, g), cand):
            shown += 1
    emit("shortOnTime", "Short on Time", by_personal(ctx, [t for t in pool if runtime(t) <= SHORT_MINUTES]))
    return out


def more_like_this(ctx, tid, row_length=ROW_LENGTH):
    a = ctx.by_id[tid]
    cand = [t for t in ctx.lib if t["id"] != tid and ctx.thumb[t["id"]] != "down" and t["id"] not in ctx.dismissed
            and similarity(a, t) >= MORE_LIKE_MIN_SIM]
    cand.sort(key=lambda t: (-similarity(a, t),) + cmp_key_tail(t, ctx))
    return [t["id"] for t in cand[:row_length]]


# ---- mood picks [4] (v1 six-term scorer, v2 inputs) ----
MOODS = {
    "thrilling": (["thriller", "action", "crime", "horror", "adventure"], [], ["chase", "heist", "survival", "suspense", "escape"], None, "Thrilling"),
    "cosy": (["family", "animation", "romance", "comedy"], ["horror", "war", "thriller"], ["heartwarming", "gentle", "charming", "friendship", "holiday"], None, "Cosy"),
    "mindBending": (["science fiction", "mystery", "thriller", "fantasy"], [], ["time", "reality", "memory", "twist", "dimension"], None, "Mind-bending"),
}
HEAVY, LIGHT = {"horror", "war", "drama", "thriller"}, {"comedy", "animation", "family", "documentary"}


def day_part(hour):
    return "morning" if 5 <= hour < 12 else "afternoon" if 12 <= hour < 17 else "evening" if 17 <= hour < 22 else "lateNight"


def mood_picks(ctx, mood, available_minutes, limit=8):
    pref, avoid, words, _, name = MOODS[mood]
    hour = datetime.fromtimestamp(ctx.now, timezone.utc).hour
    part = day_part(hour)
    budget = available_minutes
    res = []
    for t in ctx.lib:
        if ctx.excluded(t):
            continue
        rt = runtime(t)
        if budget is not None and rt > budget:
            continue
        gs = set(genres(t))
        gm = min(len(gs & set(pref)), 2) / 2.0
        text = (t["metadata"]["overview"] if t["metadata"] else "").lower()
        names = [k["name"].lower() for k in t["metadata"]["keywords"]] if t["metadata"] else []
        km = 1.0 if any(w in text or w in names for w in words) else 0.0
        mscore = min(0.6 * gm + 0.3 * 0.0 + 0.2 * km, 1.0)
        tterm = min(max(taste(ctx, t), 0.0), 1.0)
        tfit = 1 - (budget - rt) / max(budget, 1) * 0.6 if budget is not None else 0.7
        if part in ("morning", "afternoon"):
            dfit = 0.9 if gs & LIGHT else (0.3 if gs & HEAVY else 0.5)
        elif part == "evening":
            dfit = 0.7
        else:
            dfit = (0.8 if gs & HEAVY else 0.6) - (0.3 if rt > 130 else 0.0)
        r = t["metadata"]["rating"] if t["metadata"] else 5.0
        rating = min(max(r / 10, 0.0), 1.0)
        nov = fnv_jitter(t["id"], ctx.seed) / 1000.0 if ctx.jitter else 0.0
        s = 0.35 * mscore + 0.2 * tterm + 0.15 * tfit + 0.1 * dfit + 0.1 * rating + 0.1 * nov
        if gs & set(avoid):
            s -= 0.5
        if t["id"] in ctx.latest and ts(ctx.latest[t["id"]]["updated"]) > ctx.now - 3 * DAY and t["id"] not in ctx.resumable:
            s -= 0.2
        res.append((s, t))
    res.sort(key=lambda x: (-x[0],) + cmp_key_tail(x[1], ctx))
    return [{"id": t["id"], "score": round(s, 4)} for s, t in res[:limit]]


# ---- sort and filter [8] ----
def year(t):
    d = t["metadata"]["releaseDate"] if t["metadata"] else None
    return int(d[:4]) if d else None


def sort_titles(ctx, titles, key, reverse=False):
    sign = -1 if reverse else 1
    tail = lambda t: (title_key(t), t["id"])
    if key == "title":
        return _rev_title(titles) if reverse else sorted(titles, key=tail)

    def prim(t):
        if key == "recommended":
            return (0, -sign * personal_score(ctx, t), -weighted_rating(t))
        if key == "match":
            return (0, -sign * match_percent(ctx, t), -personal_score(ctx, t), -weighted_rating(t))
        if key == "yourRating":
            s = ctx.stars.get(t["id"])
            return (1, 0, -weighted_rating(t)) if s is None else (0, -sign * s, -weighted_rating(t))
        if key == "tmdbRating":
            return (0, -sign * weighted_rating(t), -(t["metadata"]["voteCount"] if t["metadata"] else 0))
        if key == "recentlyAdded":
            return (0, -sign * ts(t["addedAt"]), -weighted_rating(t))
        if key == "releaseDate":
            d = t["metadata"]["releaseDate"] if t["metadata"] else None
            return (1, 0, -weighted_rating(t)) if not d else (0, -sign * ts(d + "T00:00:00Z"), -weighted_rating(t))
        if key == "runtime":
            return (0, sign * runtime(t), -weighted_rating(t))
        raise ValueError(key)
    return sorted(titles, key=lambda t: prim(t) + tail(t))


def _rev_title(titles):
    # Title descending: the title is reversed; the id tie-break stays ascending.
    groups = {}
    for t in titles:
        groups.setdefault(title_key(t), []).append(t)
    out = []
    for k in sorted(groups, reverse=True):
        out += sorted(groups[k], key=lambda t: t["id"])
    return out


def apply_filter(ctx, f):
    out = []
    for t in ctx.lib:
        m = t["metadata"]
        if f.get("kind") and t["kind"] not in f["kind"]:
            continue
        if f.get("genre") and not set(genres(t)) & {g.lower() for g in f["genre"]}:
            continue
        if f.get("language") and (not m or m["language"] not in f["language"]):
            continue
        if f.get("yearFrom") is not None or f.get("yearTo") is not None:
            y = year(t)
            if y is None or (f.get("yearFrom") is not None and y < f["yearFrom"]) or (
                    f.get("yearTo") is not None and y > f["yearTo"]):
                continue
        if f.get("quality") and not {v["quality"] for v in t["versions"]} & set(f["quality"]):
            continue
        if f.get("source") and not {v["source"] for v in t["versions"]} & set(f["source"]):
            continue
        if f.get("runtimeMin") is not None and runtime(t) < f["runtimeMin"]:
            continue
        if f.get("runtimeMax") is not None and runtime(t) > f["runtimeMax"]:
            continue
        if f.get("minRating") is not None and (not m or m["rating"] < f["minRating"]):
            continue
        if f.get("unwatchedOnly") and t["id"] in ctx.watched:
            continue
        out.append(t)
    return out


# ---- fixture cases [10] ----
def build(fixtures):
    lib = json.load(open(os.path.join(fixtures, "library.json")))["titles"]
    per = json.load(open(os.path.join(fixtures, "personal.json")))
    ctx = Ctx(lib, per)
    r4 = lambda x: round(x, 4)
    cases = {"fixtureVersion": 1, "now": per["now"], "timeZone": per["timeZone"], "jitter": False,
             "tolerance": 0.00005}
    cases["effectiveThumbs"] = {i: ctx.thumb[i] for i in sorted(ctx.by_id) if ctx.thumb[i]}
    cases["activeDismissals"] = sorted(ctx.dismissed)
    cases["effectiveWatched"] = sorted(ctx.watched)
    cases["excluded"] = sorted(t["id"] for t in lib if ctx.excluded(t))
    cases["tasteProfile"] = {"%s:%s" % (fam, f): r4(v) for fam, _ in FAMILY_WEIGHTS
                             for f, v in sorted(ctx.profile[fam].items(), key=lambda x: str(x[0]))}
    cases["tasteAffinity"] = [{"id": i, "value": r4(taste(ctx, ctx.by_id[i]))}
                              for i in ["devs", "se7en", "babadook", "the-bear", "home-movie-2019"]]
    pairs = [("dark", "devs"), ("devs", "dark"), ("arrival", "interstellar"), ("inception", "tenet"),
             ("zodiac", "se7en"), ("zodiac", "mindhunter"), ("dark", "severance"), ("hereditary", "babadook"),
             ("whiplash", "coco"), ("paddington-2", "grand-budapest"), ("arrival", "home-movie-2019"),
             ("primer", "coherence")]
    cases["similarity"] = [{"a": a, "b": b, "value": r4(similarity(ctx.by_id[a], ctx.by_id[b]))} for a, b in pairs]
    cases["personalScore"] = [{"id": t["id"], "score": r4(personal_score(ctx, t)), "match": match_percent(ctx, t)}
                              for t in lib]
    cases["seeds"] = seeds(ctx)
    cases["rows"] = [{"rowLength": n, "minRowItems": m, "rows": rows(ctx, n, m)}
                     for n, m in [(3, 2), (3, 3), (ROW_LENGTH, MIN_ROW_ITEMS)]]
    cases["moreLikeThis"] = [{"id": i, "items": more_like_this(ctx, i)} for i in ["inception", "zodiac"]]
    cases["moodPicks"] = [{"mood": "thrilling", "availableMinutes": 120, "seed": 0, "items": mood_picks(ctx, "thrilling", 120)},
                          {"mood": "mindBending", "availableMinutes": None, "seed": 0, "items": mood_picks(ctx, "mindBending", None)}]
    keys = ["recommended", "match", "yourRating", "tmdbRating", "recentlyAdded", "releaseDate", "runtime", "title"]
    cases["sorts"] = [{"key": k, "reverse": False, "ids": [t["id"] for t in sort_titles(ctx, lib, k)]} for k in keys]
    cases["sorts"] += [{"key": k, "reverse": True, "ids": [t["id"] for t in sort_titles(ctx, lib, k, True)]}
                       for k in ["runtime", "title", "releaseDate"]]
    filters = [
        {"name": "seriesUnwatched", "filter": {"kind": ["series"], "unwatchedOnly": True}, "sort": "title"},
        {"name": "sciFiOrMystery2010s", "filter": {"genre": ["Science Fiction", "Mystery"], "yearFrom": 2010, "yearTo": 2019}, "sort": "releaseDate"},
        {"name": "fourKOnNas", "filter": {"quality": ["2160p"], "source": ["Home NAS"]}, "sort": "tmdbRating"},
        {"name": "shortAndGood", "filter": {"runtimeMax": 100, "minRating": 7.5}, "sort": "runtime"},
        {"name": "nonEnglish", "filter": {"language": ["de", "ja"]}, "sort": "recentlyAdded"},
        {"name": "movies720pOrSeedbox", "filter": {"kind": ["movie"], "quality": ["720p"], "source": ["Seedbox"]}, "sort": "title"},
    ]
    for f in filters:
        f["ids"] = [t["id"] for t in sort_titles(ctx, apply_filter(ctx, f["filter"]), f["sort"])]
    cases["filters"] = filters
    cases["jitterVectors"] = [{"id": i, "seed": s, "value": fnv_jitter(i, s)}
                              for i, s in [("dark", 0), ("dark", 1), ("home-movie-2019", 20444), ("", 0)]]
    cases["trailerUrls"] = [{"id": t["id"], "web": "https://www.youtube.com/watch?v=" + t["metadata"]["trailerKey"],
                             "android": "vnd.youtube:" + t["metadata"]["trailerKey"]}
                            for t in lib if t["metadata"] and t["metadata"]["trailerKey"]][:3]
    # Guard: a match value exactly on .5 would make rounding fragile across platforms.
    for t in lib:
        m = 50.0 + 49.0 * min(max((personal_score(ctx, t) - 0.25) / 0.5, 0.0), 1.0)
        assert abs((m - math.floor(m)) - 0.5) > 1e-6, t["id"]
    return cases


if __name__ == "__main__":
    fx = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(os.path.abspath(__file__)), "fixtures")
    data = build(fx)
    path = os.path.join(fx, "cases.json")
    if "--check" in sys.argv:
        old = json.load(open(path))
        print("OK" if old == json.loads(json.dumps(data)) else "MISMATCH")
        sys.exit(0 if old == json.loads(json.dumps(data)) else 1)
    with open(path, "w") as f:
        json.dump(data, f, indent=2, ensure_ascii=False)
        f.write("\n")
    print("wrote", path)
