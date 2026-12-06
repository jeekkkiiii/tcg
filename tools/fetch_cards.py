#!/usr/bin/env python3
"""Scrape the official English Gundam Card Game database into cards_en.json."""
import hashlib
import html as htmllib
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = "https://www.gundam-gcg.com/en/cards/"
UA = "gcg-table-tracker-cardlist/1.0"
HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, ".cache")
OUT = os.path.join(os.path.dirname(HERE), "core", "src", "main", "resources", "cards_en.json")
DELAY = 0.3

KINDS = {"UNIT": "UNIT", "PILOT": "PILOT", "BASE": "BASE",
         "EX BASE": "EX_BASE", "UNIT TOKEN": "TOKEN_UNIT"}  # COMMAND handled separately

_PKG_RE = re.compile(r'class="[^"]*js-selectBtn-package[^"]*"[^>]*?data-val="([^"]*)"', re.S)
_LINK_RE = re.compile(r'detailSearch=([A-Za-z0-9_\-]+)')
_ALT_RE = re.compile(r'_p\d+$')


def _clean(s):
    return re.sub(r"\s+", " ", htmllib.unescape(re.sub(r"<[^>]+>", " ", s))).strip()


def parse_packages(html):
    out = []
    for v in _PKG_RE.findall(html):
        if v and v not in out:
            out.append(v)
    return out


def parse_list_variants(html):
    """Ordered dict: base id -> list of raw ids (base itself and/or _pN variants)."""
    groups = {}
    for raw in _LINK_RE.findall(html):
        groups.setdefault(_ALT_RE.sub("", raw), [])
        if raw not in groups[_ALT_RE.sub("", raw)]:
            groups[_ALT_RE.sub("", raw)].append(raw)
    return groups


def parse_list(html):
    return list(parse_list_variants(html).keys())


def _fields(html):
    fields = {}
    for label, val in re.findall(r'<dt class="dataTit">(.*?)</dt>\s*<dd class="dataTxt[^"]*">(.*?)</dd>', html, re.S):
        fields.setdefault(_clean(label), _clean(val))
    return fields


def _num(s):
    s = (s or "").strip()
    if s in ("", "-"):
        return 0
    return int(s.lstrip("+"))


def parse_detail(html, card_id):
    m = re.search(r'<h1 class="cardName">(.*?)</h1>', html, re.S)
    if not m:
        return None
    name = _clean(m.group(1))
    f = _fields(html)
    typ = f.get("TYPE", "")
    where = re.search(r"\[([A-Za-z0-9]+)\]", f.get("Where to get it", ""))
    pilot = None
    if typ == "COMMAND":
        tm = re.search(r'<div class="dataTxt isRegular">(.*?)</div>', html, re.S)
        pm = re.search(r"【Pilot】\s*\[([^\]]+)\]", htmllib.unescape(tm.group(1)) if tm else "")
        if not pm:
            return None
        kind, pilot = "COMMAND_PILOT", pm.group(1).strip()
    elif typ in KINDS:
        kind = KINDS[typ]
    else:
        return None
    prefix = card_id.split("-")[0]
    if kind in ("TOKEN_UNIT", "EX_BASE") or prefix in ("T", "R"):
        set_code = where.group(1) if where else prefix
    else:
        set_code = prefix
    return {"id": card_id, "name": name, "kind": kind, "ap": _num(f.get("AP")),
            "hp": _num(f.get("HP")), "set": set_code, "pilotName": pilot}


def http(url, data=None):
    req = urllib.request.Request(url, data=data, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read().decode("utf-8")


def cached(key, fn, delay=False):
    path = os.path.join(CACHE, hashlib.sha1(key.encode()).hexdigest()[:10] + "_" +
                        re.sub(r"[^A-Za-z0-9_.-]", "_", key)[:60] + ".html")
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            return f.read()
    if delay:
        time.sleep(DELAY)
    try:
        body = fn()
    except urllib.error.HTTPError as e:
        if e.code != 404:
            raise
        body = ""
    os.makedirs(CACHE, exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(body)
    return body


def main():
    index = cached("index", lambda: http(BASE + "index.php"))
    packages = parse_packages(index)
    print("packages:", len(packages), file=sys.stderr)
    variants = {}
    for p in packages:
        body = cached("list_" + p, lambda p=p: http(BASE + "index.php", urllib.parse.urlencode({"package": p}).encode()), True)
        for base_id, raws in parse_list_variants(body).items():
            variants.setdefault(base_id, raws)
    print("card ids:", len(variants), file=sys.stderr)
    cards = {}
    skipped = 0
    for i, (cid, raws) in enumerate(sorted(variants.items())):
        card = None
        body = ""
        for raw in raws:
            body = cached("detail_" + raw, lambda raw=raw: http(BASE + "detail.php?detailSearch=" + raw), True)
            card = parse_detail(body, cid)
            if body:
                break
        if card:
            cards[cid] = card
        else:
            reason = None
            if not body:
                reason = "no page for any variant (404/empty)"
            elif not re.search(r'<h1 class="cardName">', body):
                reason = "page has no card name"
            elif _fields(body).get("TYPE") in KINDS:
                reason = "tracked TYPE %s failed to parse" % _fields(body).get("TYPE")
            if reason:
                skipped += 1
                print("skipped %s: %s" % (cid, reason))
        if i % 200 == 0:
            print(i, "/", len(variants), file=sys.stderr)
    out = [cards[k] for k in sorted(cards)]
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8") as f:
        f.write("[\n" + ",\n".join(json.dumps(c, ensure_ascii=False) for c in out) + "\n]\n")
    counts = {}
    for c in out:
        counts[c["kind"]] = counts.get(c["kind"], 0) + 1
    print(len(out), "cards", counts)
    print("skipped (unexpected):", skipped)


if __name__ == "__main__":
    main()
