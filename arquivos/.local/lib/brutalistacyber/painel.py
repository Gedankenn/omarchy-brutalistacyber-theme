"""Collect one independent widget source and keep the last valid snapshot.
Codex quota request follows hermes-os/glasshaus (MIT)."""
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import shutil
import signal
import subprocess
import sys
import tempfile
import time

HOME = Path.home()
CACHE = HOME / '.cache/brutalistacyber'


def run(args, seconds, data=None):
    with subprocess.Popen(args, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                          stderr=subprocess.DEVNULL, start_new_session=True) as proc:
        try:
            out, _ = proc.communicate(data, timeout=seconds)
        except subprocess.TimeoutExpired:
            os.killpg(proc.pid, signal.SIGKILL)
            raise
        if proc.returncode:
            raise ValueError('command failed')
        return json.loads(out)


def percent(value):
    if type(value) not in (float, int) or not 0 <= value <= 100:
        raise ValueError('invalid quota')
    return value


def codex(tokens):
    headers = ('Authorization: Bearer ' + tokens['access_token'] +
               '\nChatGPT-Account-Id: ' + tokens['account_id'] + '\n')
    reply = run(['curl', '-qfsS', '--connect-timeout', '5', '-m', '12',
                 '-A', 'omalauncher-widget', '-H', '@-', '-H', 'Accept: application/json',
                 'https://chatgpt.com/backend-api/wham/usage'], 15, headers.encode())
    windows = []
    for key in ('primary_window', 'secondary_window'):
        w = reply['rate_limit'].get(key)
        if w:
            windows.append(dict(minutes=w['limit_window_seconds']/60,
                                reset=w.get('reset_at'), used=percent(w['used_percent'])))
    return dict(windows=windows)


def gemini():
    agy = shutil.which('agy') or HOME / '.local/share/mise/installs/antigravity-cli/latest/agy'
    reply = run([agy, 'usage', '--json'], 15)
    if reply.get('status') != 'SUCCESS':
        raise ValueError('agy unavailable')
    windows = []
    for group in reply['command']['data']['groups']:
        if 'gemini' not in group['name'].lower():
            continue
        for w in group['buckets']:
            reset = w.get('reset_time')
            if reset:
                reset = int(dt.datetime.fromisoformat(reset).timestamp())
            windows.append(dict(name='Gemini', window=w['window'], reset=reset,
                                paused=bool(w.get('disabled')),
                                used=percent(100 - 100*w['remaining_fraction'])))
    return dict(windows=windows)


def usage():
    result = run([sys.executable, Path(__file__).with_name('uso.py')], 16)
    if result.get('oc_error'):
        raise ValueError('database unavailable')
    return result


def validate(source, result):
    if source == 'usage':
        if not any(row.get('total', 0) > 0 for row in result['rows']):
            raise ValueError('empty snapshot')
        return
    windows = result['windows']
    if not windows:
        raise ValueError('no windows')
    for w in windows:
        percent(w['used'])
        if w.get('reset') is not None and w['reset'] <= time.time():
            raise ValueError('expired')
    if source == 'gemini' and not any(w['window'] == 'weekly' for w in windows):
        raise ValueError('missing weekly quota')


def save(path, result):
    path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=path.parent, mode='w', delete=False) as tmp:
        json.dump(result, tmp, allow_nan=False)
    try:
        os.replace(tmp.name, path)
    finally:
        Path(tmp.name).unlink(missing_ok=True)


def collect(source):
    empty = dict(rows=[], windows=[], cached=False, unavailable=True)
    path = CACHE / (source + '.json')
    if source == 'codex':
        try:
            tokens = json.loads((Path(os.getenv('CODEX_HOME', HOME/'.codex'))/'auth.json').read_text())['tokens']
            account = hashlib.sha256(tokens['account_id'].encode()).hexdigest()[:20]
            path = CACHE / ('codex-' + account + '.json')
        except Exception:
            return dict(empty, login=True)
    try:
        result = codex(tokens) if source == 'codex' else {'usage': usage, 'gemini': gemini}[source]()
        validate(source, result)
    except Exception:
        try:
            result = json.loads(path.read_text())
            if not isinstance(result['stamp'], int):
                return empty
            if source == 'usage':
                validate(source, result)
            else:
                result['windows'] = [w for w in result['windows']
                                     if (w.get('reset') or result['stamp'] + 3600) > time.time()]
                if not result['windows']:
                    return empty
            return dict(result, cached=True)
        except Exception:
            return empty
    result.setdefault('stamp', int(time.time()))
    result['cached'] = False
    try:
        save(path, result)
    except OSError:
        pass
    return result


if __name__ == '__main__':
    print(json.dumps(collect(sys.argv[1])))
