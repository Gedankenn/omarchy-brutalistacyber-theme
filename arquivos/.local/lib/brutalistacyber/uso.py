import datetime as dt, json, sqlite3, os
from pathlib import Path
from painel import CACHE, save
home=Path.home()
today=dt.date.today()
week=today-dt.timedelta(days=today.weekday())
month=today.replace(day=1)
nextmonth=(month+dt.timedelta(days=32)).replace(day=1)
rows={}
def add(key,stamp,n):
    day=(dt.datetime.fromtimestamp(stamp/1000) if isinstance(stamp,int) else dt.datetime.fromisoformat(stamp).astimezone()).date()
    if n<=0 or day>today:return
    r=rows.setdefault(key,dict(name=key,week=0,month=0,total=0,start=str(day),days=[0]*14))
    r['start']=min(str(day),r['start'])
    r['total']+=n
    if day>=week:r['week']+=n
    if day>=month:r['month']+=n
    ago=(today-day).days
    if ago<14:r['days'][13-ago]+=n
def lines(path,field):
    with path.open('rb') as f:
        for line in f:
            if field not in line:continue
            try:yield json.loads(line)
            except ValueError:continue
def scan(path, codex):
    totals = {}
    prev = 0
    steps = set()
    for e in lines(path, b'token_count' if codex else b'_tokens'):
        try:
            if codex:
                p = e.get('payload') or {}
                if e.get('type') != 'event_msg' or p.get('type') != 'token_count':
                    continue
                info = p.get('info') or {}
                n = (info.get('total_token_usage') or {}).get('total_tokens')
                if type(n) is not int or n < 0:
                    continue
                stamp = e['timestamp']
                value = n-prev if n >= prev else n
                label = 'Codex'
            else:
                if 'input_tokens' not in e:
                    continue
                stamp = e['created_at']
                key = e.get('step_index'), stamp
                model = (e.get('model') or '').lower()
                if key in steps or 'claude' in model:
                    continue
                value = sum(e.get(k) or 0 for k in
                            ('input_tokens','output_tokens','cache_read_tokens','cache_write_tokens'))
                label = 'Gemini' if 'gemini' in model else 'AGY '+(model.split('-')[0] or 'outros')
            day = dt.datetime.fromisoformat(stamp).astimezone().date().isoformat()
            if codex:
                prev = n
            else:
                steps.add(key)
            if value > 0:
                totals[label,day] = totals.get((label,day),0) + value
        except (ValueError, KeyError, AttributeError, TypeError, OverflowError):
            continue
    return [[k,d,n] for (k,d),n in totals.items()]


# Store only daily aggregates. A changed transcript is always scanned from its start.
index = CACHE/'transcripts-v1.json'
try:
    old = json.loads(index.read_text())
    if not isinstance(old, dict):
        old = {}
except (OSError, ValueError):
    old = {}
current = {}
def include(path, codex):
    stat = path.stat()
    signature = [stat.st_ino, stat.st_size, stat.st_mtime_ns, str(dt.datetime.now().astimezone().tzinfo), os.getenv('TZ')]
    key = str(path)
    entry = old.get(key)
    if not isinstance(entry, dict) or entry.get('signature') != signature or not isinstance(entry.get('days'), list):
        entry = dict(signature=signature, days=scan(path,codex))
    current[key] = entry
    for label,day,value in entry['days']:
        add(label,day,value)


root=Path(os.getenv('CODEX_HOME',home/'.codex'))
seen=set()
for folder in ('sessions','archived_sessions'):
    for f in (root/folder).rglob('*.jsonl'):
        if f.name not in seen:
            include(f, True)
            seen.add(f.name)
for f in (home/'.gemini/antigravity-cli/brain').glob('*/.system_generated/logs/transcript_full.jsonl'):
    include(f, False)
if current != old:
    try:
        save(index,current)
    except OSError:
        pass
db=home/'.local/share/opencode/opencode.db'
providers=set()
try:
    con=sqlite3.connect(db.as_uri()+'?mode=ro',uri=True,timeout=2)
    for ts,prov,model,raw in con.execute("select time_created,json_extract(data,'$.model.providerID'),json_extract(data,'$.model.id'),json_extract(data,'$.tokens') from session_message where type='assistant'"):
        if not raw or 'claude' in (model or '').lower() or 'anthropic' in (prov or '').lower():continue
        t=json.loads(raw)
        n=sum(t.get(x) or 0 for x in ['input','output','reasoning'])+sum((t.get('cache') or {}).get(x) or 0 for x in ['read','write'])
        key=prov or 'desconhecido'
        providers.add(key)
        is_grok='grok' in (model or '').lower() or (prov or '').lower() in ('xai','x-ai')
        add('Grok' if is_grok else 'OpenCode',ts,n)
        add('OC / '+key,ts,n)
    con.close()
except sqlite3.Error:
    oc_error=db.exists()
else:oc_error=False
names=['Codex','Gemini','OpenCode','Grok']
def midnight(d):return int(dt.datetime.combine(d,dt.time()).timestamp())
print(json.dumps(dict(oc_error=oc_error,rows=[rows.get(k,dict(name=k)) for k in names]+[v for k,v in rows.items() if k not in names and not k.startswith('OC / ')],oc=[rows['OC / '+k] for k in sorted(providers) if 'OC / '+k in rows],week=midnight(week+dt.timedelta(days=7)),month=midnight(nextmonth),stamp=int(dt.datetime.now().timestamp()))))
