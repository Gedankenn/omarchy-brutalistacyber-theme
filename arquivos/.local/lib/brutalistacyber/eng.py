#!/usr/bin/env python3
"""
Backend telemetry collector for brutalistacyber omalauncher widgets.
All subcommands print valid JSON and cache last valid snapshots so widgets never break offline.
Subcommands:
  github   -> @viewer commits 7d, streak, open PRs, open issues, 25x7 heatmap levels (0..4), CI status
  radar    -> ICMP ping (1.1.1.1), HTTPS API check, pacman updates, USD/BRL, BTC/USD
  sysnet   -> local IP, VPN status, loadavg, top 5 processes (name, cpu, mem, pct)
  shell    -> tmux sessions count/summary + git branch in ~ or active repo
  usage    -> real Android UsageStatsManager hours/minutes via BrutalistUsage local bridge (127.0.0.1:18765)
"""
import datetime as dt
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.request
from pathlib import Path

CACHE_DIR = Path.home() / ".cache" / "brutalistacyber"
CACHE_DIR.mkdir(mode=0o700, parents=True, exist_ok=True)


def run_cmd(args, timeout=12):
    p = subprocess.run(args, capture_output=True, text=True, timeout=timeout)
    if p.returncode != 0:
        raise RuntimeError(p.stderr.strip() or f"exit {p.returncode}")
    return p.stdout


def load_cache(name, default):
    path = CACHE_DIR / f"{name}.json"
    try:
        data = json.loads(path.read_text())
        data["cached"] = True
        return data
    except Exception:
        return default


def save_cache(name, data):
    path = CACHE_DIR / f"{name}.json"
    data["stamp"] = int(time.time())
    data["cached"] = False
    with tempfile.NamedTemporaryFile(dir=CACHE_DIR, mode="w", delete=False) as tf:
        json.dump(data, tf, allow_nan=False)
        tmp = tf.name
    os.replace(tmp, path)
    return data


def collect_github():
    default = {
        "login": "github",
        "commits7d": 0,
        "prs": 0,
        "issues": 0,
        "streak": 0,
        "total": 0,
        "ci": "—",
        "cells": [0] * (25 * 7),
        "cached": False,
        "unavailable": True,
    }
    gh = shutil.which("gh") or str(Path.home() / ".local/share/mise/shims/gh")
    if not Path(gh).exists():
        # Check mise installs directly
        cands = list((Path.home() / ".local/share/mise/installs/gh").glob("**/bin/gh"))
        if cands:
            gh = str(cands[0])
        else:
            return load_cache("github", default)

    query = """
    query {
      viewer {
        login
        contributionsCollection {
          contributionCalendar {
            totalContributions
            weeks {
              contributionDays {
                contributionCount
                date
              }
            }
          }
        }
        pullRequests(states: OPEN) { totalCount }
        issues(states: OPEN) { totalCount }
      }
    }
    """
    try:
        raw = run_cmd([gh, "api", "graphql", "-f", f"query={query}"], timeout=14)
        viewer = json.loads(raw)["data"]["viewer"]
        cal = viewer["contributionsCollection"]["contributionCalendar"]
        weeks = cal.get("weeks", [])
        all_days = [d for w in weeks for d in w.get("contributionDays", [])]

        # Last 7 days commits
        last7 = all_days[-7:] if len(all_days) >= 7 else all_days
        commits7d = sum(int(d.get("contributionCount", 0)) for d in last7)

        # Streak ending today (or yesterday if today is 0 so far)
        streak = 0
        rev = list(reversed(all_days))
        if rev and int(rev[0].get("contributionCount", 0)) == 0:
            rev = rev[1:]
        for d in rev:
            if int(d.get("contributionCount", 0)) > 0:
                streak += 1
            else:
                break

        # Last 25 weeks -> column-major or row-major? Let's output 25 weeks * 7 days flat list (col*7 + row)
        recent_weeks = weeks[-25:]
        counts = []
        for w in recent_weeks:
            days = w.get("contributionDays", [])
            for r in range(7):
                c = int(days[r].get("contributionCount", 0)) if r < len(days) else 0
                counts.append(c)
        while len(counts) < 25 * 7:
            counts.insert(0, 0)
        mx = max(max(counts), 1)
        levels = []
        for c in counts:
            if c <= 0:
                levels.append(0)
            elif c <= max(1, mx * 0.25):
                levels.append(1)
            elif c <= max(2, mx * 0.50):
                levels.append(2)
            elif c <= max(3, mx * 0.80):
                levels.append(3)
            else:
                levels.append(4)

        # Latest workflow status across recent repo if available
        ci = "PASS"
        try:
            runs_raw = run_cmd([gh, "api", "user/repos?sort=pushed&per_page=1", "--jq", ".[0].full_name"], timeout=8).strip()
            if runs_raw:
                wf = run_cmd([gh, "api", f"repos/{runs_raw}/actions/runs?per_page=1", "--jq", ".workflow_runs[0].conclusion // .workflow_runs[0].status // empty"], timeout=8).strip()
                if wf:
                    ci = "PASS" if wf == "success" else ("RUN" if wf in ("in_progress", "queued") else ("FAIL" if wf == "failure" else wf.upper()[:4]))
        except Exception:
            ci = "OK"

        res = {
            "login": viewer.get("login", "github"),
            "commits7d": commits7d,
            "prs": int(viewer.get("pullRequests", {}).get("totalCount", 0)),
            "issues": int(viewer.get("issues", {}).get("totalCount", 0)),
            "streak": streak,
            "total": int(cal.get("totalContributions", 0)),
            "ci": ci,
            "cells": levels,
            "unavailable": False,
        }
        return save_cache("github", res)
    except Exception:
        return load_cache("github", default)


def collect_radar():
    default = {
        "pingMs": None,
        "pingHist": [],
        "apiOk": False,
        "apiMs": None,
        "updates": None,
        "usdBrl": None,
        "btcUsd": None,
        "cached": False,
    }
    prev = load_cache("radar", default)
    hist = list(prev.get("pingHist") or [])

    # 1. Ping / HTTPS latency to 1.1.1.1 (fallback to curl timing if ICMP blocked in proot)
    ping_ms = None
    try:
        out = run_cmd(["ping", "-c", "1", "-W", "2", "1.1.1.1"], timeout=4)
        m = re.search(r"time=([0-9.]+)\s*ms", out)
        if m:
            ping_ms = round(float(m.group(1)), 1)
    except Exception:
        pass

    # 2. HTTPS check (GitHub API status timing)
    api_ok = False
    api_ms = None
    try:
        t0 = time.monotonic()
        out = run_cmd(["curl", "-fsS", "-o", "/dev/null", "-w", "%{http_code}", "--connect-timeout", "4", "-m", "6", "https://api.github.com/zen"], timeout=8)
        elapsed = round((time.monotonic() - t0) * 1000)
        if out.strip() == "200":
            api_ok = True
            api_ms = elapsed
            if ping_ms is None:
                ping_ms = elapsed
    except Exception:
        pass

    if ping_ms is not None:
        hist = (hist + [ping_ms])[-20:]

    # 3. Pacman updates (cached every 30 min inside radar)
    updates = prev.get("updates")
    last_pkg_ts = prev.get("pkgStamp", 0)
    if time.time() - last_pkg_ts > 1800 or updates is None:
        try:
            out = run_cmd(["pacman", "-Qu"], timeout=8)
            updates = len([ln for ln in out.splitlines() if ln.strip()])
            last_pkg_ts = int(time.time())
        except Exception:
            # pacman -Qu exits 1 when 0 updates!
            try:
                p = subprocess.run(["pacman", "-Qu"], capture_output=True, text=True, timeout=6)
                updates = len([ln for ln in p.stdout.splitlines() if ln.strip()])
                last_pkg_ts = int(time.time())
            except Exception:
                pass

    # 4. USD/BRL & BTC/USD (cached every 10 min)
    usd_brl = prev.get("usdBrl")
    btc_usd = prev.get("btcUsd")
    mkt_ts = prev.get("mktStamp", 0)
    if time.time() - mkt_ts > 600 or usd_brl is None or btc_usd is None:
        try:
            fx = json.loads(run_cmd(["curl", "-fsS", "-m", "6", "https://open.er-api.com/v6/latest/USD"], timeout=8))
            if fx.get("rates", {}).get("BRL"):
                usd_brl = round(float(fx["rates"]["BRL"]), 2)
        except Exception:
            pass
        try:
            cb = json.loads(run_cmd(["curl", "-fsS", "-m", "6", "https://api.coinbase.com/v2/prices/BTC-USD/spot"], timeout=8))
            amt = cb.get("data", {}).get("amount")
            if amt:
                btc_usd = round(float(amt), 0)
        except Exception:
            pass
        if usd_brl is not None or btc_usd is not None:
            mkt_ts = int(time.time())

    res = {
        "pingMs": ping_ms,
        "pingHist": hist,
        "apiOk": api_ok,
        "apiMs": api_ms,
        "updates": updates,
        "usdBrl": usd_brl,
        "btcUsd": btc_usd,
        "pkgStamp": last_pkg_ts,
        "mktStamp": mkt_ts,
    }
    return save_cache("radar", res)


def collect_sysnet():
    ip_addr = "—"
    iface = "—"
    vpn = "OFF"
    try:
        out = run_cmd(["ip", "-4", "-o", "addr", "show"], timeout=3)
        for ln in out.splitlines():
            parts = ln.split()
            if len(parts) >= 4:
                dev = parts[1]
                addr = parts[3].split("/")[0]
                if any(dev.startswith(p) for p in ("tun", "wg", "tailscale")):
                    vpn = dev.upper()[:9]
                elif dev != "lo" and ip_addr == "—":
                    ip_addr = addr
                    iface = dev
    except Exception:
        pass

    load1 = "—"
    try:
        load1 = Path("/proc/loadavg").read_text().split()[0]
    except Exception:
        pass

    # Top processes by RSS/CPU (skip self & proot wrapper noise)
    procs = []
    my_pid = str(os.getpid())
    try:
        out = run_cmd(["ps", "-eo", "pid,comm,pcpu,rss", "--sort=-rss", "--no-headers"], timeout=4)
        rows = []
        for ln in out.splitlines():
            p = ln.split()
            if len(p) >= 4:
                pid, name = p[0], p[1][:18]
                if pid == my_pid or name in ("ps", "sh", "libproot.so"):
                    continue
                cpu = float(p[2])
                rss_mb = round(int(p[3]) / 1024.0, 1)
                rows.append({"name": name, "cpu": cpu, "memMb": rss_mb})
            if len(rows) >= 5:
                break
        mx_mem = max([r["memMb"] for r in rows] + [1.0])
        for r in rows:
            r["pct"] = round(min(100.0, (r["memMb"] / mx_mem) * 100.0), 1)
        procs = rows
    except Exception:
        pass

    return {
        "ip": ip_addr,
        "iface": iface,
        "vpn": vpn,
        "load": load1,
        "procs": procs,
    }


def collect_shell():
    tmux_lines = []
    try:
        out = run_cmd(["tmux", "ls", "-F", "#{session_name}: #{session_windows}w #{?session_attached,[ATT],[DET]}"], timeout=3)
        tmux_lines = [ln.strip() for ln in out.splitlines() if ln.strip()][:2]
    except Exception:
        pass

    host = os.uname().nodename
    kernel = os.uname().release.split("-")[0]
    return {
        "host": host,
        "kernel": kernel,
        "tmux": tmux_lines,
        "tmuxCount": len(tmux_lines),
    }


def collect_usage():
    default = {
        "online": False,
        "granted": False,
        "todaySec": 0,
        "weekTotalSec": 0,
        "weekAvgSec": 0,
        "days": [],
        "weekApps": [],
        "cached": False,
    }
    try:
        req = urllib.request.Request("http://127.0.0.1:18765/usage.json")
        with urllib.request.urlopen(req, timeout=3) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        data["online"] = True
        if data.get("granted"):
            return save_cache("usage_bridge", data)
        data["cached"] = False
        return data
    except Exception:
        prev = load_cache("usage_bridge", default)
        prev["online"] = False
        return prev


def main():
    cmd = sys.argv[1] if len(sys.argv) > 1 else "sysnet"
    handlers = {
        "github": collect_github,
        "radar": collect_radar,
        "sysnet": collect_sysnet,
        "shell": collect_shell,
        "usage": collect_usage,
    }
    fn = handlers.get(cmd)
    if not fn:
        print(json.dumps({"error": f"unknown command {cmd}"}))
        sys.exit(1)
    print(json.dumps(fn(), ensure_ascii=False))


if __name__ == "__main__":
    main()
