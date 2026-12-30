"""Summarise complete numeric events without exporting positions or road names."""
from collections import Counter, defaultdict
from pathlib import Path
import re
import sys


def delta(a, b, name):
    return b[name]-a[name] if 0 <= a.get(name, -1) <= b.get(name, -1) else None


def intervals(path):
    previous = {}
    for line in path.read_bytes().splitlines(keepends=True):
        if not line.endswith(b'\n') or b'\0' in line:
            continue
        text = line.decode('utf-8', 'replace')
        if not re.match(r'^\d+ ', text):
            continue
        n = {k:int(v) for k,v in re.findall(r'\b(\w+)=(-?\d+)(?=\s|$)', text)}
        if 'seqNo' not in n:
            continue
        t = int(text.split()[0])
        if 'TP25 perf=' in text:
            kind = text.split('TP25 perf=')[1].split()[0]
            if kind in ('rx','out') and {'pid','start','ms','firstMs'} <= n.keys():
                key = kind,n['pid'],n['start']
                a = previous.get(key)
                previous[key] = n
                if a and delta(a,n,'ms'):
                    yield t,kind,n,a
                else:
                    yield t,kind,n,None
            elif kind=='cpu':
                yield t,kind,{name:(int(pid),int(seconds)) for name,pid,seconds in
                    re.findall(r'\b(navStartup|screen|displaymanager|videoencoderservice|j9|clusterd|cl_render|dio_manager|mapviewer|navigation)=(\d+)/(\d+)',text)},None
            elif kind=='bind':
                yield t,kind,n,None
        else:
            yield t,'event',n,text


def report(path):
    timings = defaultdict(list)
    counts = Counter()
    seen = set()
    phases = defaultdict(Counter)
    last_cpu = {}
    rx = {}
    render = {}
    launches = {}
    requests = []
    phase = None
    cache = None
    def timing(key, value):
        if value is not None and value>=0:
            timings[key].append(value)
    for t,kind,b,a in intervals(path):
        if kind in ('out','rx'):
            key = kind,b['pid'],b['start']
            if kind=='rx':
                rx[key] = b
            elif b['firstMs']>=0:
                render[b['pid']] = b
            if b['firstMs']>=0 and key not in seen:
                timing(kind+'.firstMs', b['firstMs'])
                seen.add(key)
            if kind=='rx' and b.get('idrMs',-1)>=0 and ('idr',key) not in seen:
                timing('rx.idrMs',b['idrMs'])
                seen.add(('idr',key))
            if not a:
                continue
            if kind=='rx':
                if b.get('shows')!=a.get('shows') or b.get('resumeMs')!=a.get('resumeMs'):
                    timing('rx.resumeMs',b.get('resumeMs'))
                if any(a.get(k)!=b.get(k) for k in ('mode','reason','pauses','shows','fallbacks')):
                    continue
                group = 'rx.'+{0:'live',1:'paused',2:'resume'}.get(b.get('mode'),'unknown')
                keys = ('frames','bytes','published','skipped','g100')
            else:
                if a['firstMs']<0:
                    continue
                group = 'out'
                keys = ('post','refresh','g100','g250','merged','decodeerr','bliterr','posterr','ringreset')
            d = {k:delta(a,b,k) for k in ('ms',)+keys}
            if None in d.values():
                continue
            phases[group].update(d)
            cpu = delta(a,b,'cpuMs')
            if cpu is not None:
                phases[group].update(cpu=cpu,clock=d['ms'])
        elif kind=='cpu':
            for name,(pid,seconds) in b.items():
                prev = last_cpu.get(name)
                if phase and prev and prev[0]==pid and seconds>=prev[1] and 5000<=t-prev[2]<=20000:
                    phases['cpu.'+phase+'.'+name].update(cpu=(seconds-prev[1])*1000, clock=t-prev[2])
                last_cpu[name] = pid,seconds,t
        elif kind=='bind':
            timing('launch.bindMs',b.get('bindMs'))
            if b.get('bindMs',-1)>=0 and b.get('wall',-1)>=0:
                launches[b['pid']]=b
            counts['launch.timeouts']=max(counts['launch.timeouts'],b.get('timeouts',0))
        else:
            if 'TP25 layers ' in a:
                cp_layers = re.search(r'\bhold=58(?:,33)?(?:\s|$)', a)
                current = ('VW' if 'primary=true' in a else 'CP' if cp_layers and b.get('rx')==1 else 'other')
                current += '.lvds'+str(b.get('lvds',-1))+'.vw'+str(b.get('vwVisible',-1))
                if current!=phase:
                    phase=current
                    last_cpu.clear()
                counts['layers.'+phase]+=1
            if 'TP25 layout request=' in a or 'TP25 session=' in a:
                last_cpu.clear()
                phase=None
                if re.search(r'\blayout request=58(?:,33)?(?:\s|$)', a):
                    requests.append(t)
            if 'TP25 layout reply=' in a:
                if 'match=true' in a:
                    wanted = re.search(r'\bwanted=(\d+(?:,\d+)*)(?:\s|$)', a)
                    token=(wanted.group(1) if wanted else None, t-b.get('afterRequestMs',-1))
                    if token not in seen:
                        timing('display.'+str(token[0])+'.ackMs',b.get('afterRequestMs'))
                        seen.add(token)
                else:
                    counts['layout.otherOrFailed']+=1
            if 'radar=cache ' in a:
                cache=b
            if 'db=main ' in a:
                timing('db.openMs',b.get('ms'))
            if 'hud=live ' in a:
                owner=next((x for x in ('phone','demo','radar') if 'owner='+x+' ' in a),'unknown')
                ok='picture=true' in a
                counts['hud.'+owner+('.picture' if ok else '.failed')]+=1
                if ok:
                    timing('hud.'+owner+'.setupMs',b.get('setupMs'))
            if 'hud=distance ' in a and 'owner=phone ' in a:
                timing('hud.phone.queueMs',b.get('queueMs'))
            if 'stage=first_ack ' in a:
                timing('hud.firstAckMs',b.get('startupMs'))
            if 'DZ1 dropped ' in a:
                counts['log.dropped']+=b.get('count',0)
            if 'lastBap38=6 ' in a:
                counts['status.mobileNavigation']+=1
    # C11 fps-before.csv uses first IDR as the origin. Pair only the first
    # renderer of each stream. Resumes and unrelated rebinds are different.
    for r in rx.values():
        if r.get('idrMs',-1)<0:
            continue
        idr=r['start']+r['idrMs']
        windows=[row for row in render.values() if r['start']<=row['start']<=r['ms']
                 and idr<=row.get('ready',-1)<=r['ms'] and row['ready']-idr<=15000]
        if not windows:
            continue
        w=min(windows,key=lambda row:row['start'])
        timing('idr_window_ms',w['ready']-idr)
        timing('idr_post_ms',w['start']+w['firstMs']-idr)
        launch=launches.get(w['pid'])
        if launch:
            # Use only the short command-delivery interval from wall time.
            elapsed=launch['start']+launch['bindMs']-idr
            delivered=[q-launch['wall'] for q in requests if 0<=q-launch['wall']<=1600]
            if delivered and elapsed>=0:
                timing('idr_request_ms',elapsed+min(delivered))
    for name,v in sorted(timings.items()):
        v.sort()
        print(name, 'n',len(v),'p50',v[(len(v)-1)//2],'p95',v[(95*len(v)-1)//100],'max',v[-1])
    for name,v in sorted(phases.items()):
        info = {}
        if 'clock' in v:
            info.update(cpuWindowS=v['clock']/1000, cpuPct=round(v['cpu']*100/v['clock'],2))
        if v['ms']:
            info['sampledSeconds']=v['ms']/1000
            info['fps']=round(1000*v['post' if name=='out' else 'frames']/v['ms'],2)
            if 'bytes' in v:
                info['Mbps']=round(0.008*v['bytes']/v['ms'],3)
        info.update((k,n) for k,n in v.items() if k not in ('ms','cpu','clock'))
        print(name, ' '.join('%s=%s'%item for item in info.items()))
    if cache:
        print('cache.last', ' '.join('%s=%s'%(k,cache.get(k,'?')) for k in ('hits','reads','evictions','readMs','readMaxMs')))
    for name,value in sorted(counts.items()):
        print(name,value)
    if not seen:
        print('Нет полных замеров запуска или ответа дисплея')


if __name__=='__main__':
    for filename in sys.argv[1:]:
        path=Path(filename)
        print(path.parent.name)
        report(path)
