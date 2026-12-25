"""Prepare two locally supplied speech takes. No text or route data is sent by the build.
Each take reads the ten sentences in ORDER, with a pause between sentences.
Usage: python3 tools/junction_audio.py Svetlana.mp3 Dmitry.mp3 private/junction-v1.zip
"""
from pathlib import Path
import subprocess, sys, math, struct
from release import archive

ORDER = (
    (1, "Контроль стоп-линии.", "Стоп-линия."),
    (3, "Контроль стоп-линии и разметки.", "Стоп-линия и разметка."),
    (5, "Контроль стоп-линии и полос.", "Стоп-линия и полосы."),
    (6, "Контроль полос и разметки.", "Полосы и разметка."),
    (7, "Контроль стоп-линии, полос и разметки.", "Стоп-линия, полосы и разметка."),
)

def prepare(path):
    data=subprocess.check_output(['ffmpeg','-loglevel','error','-i',path,'-ar','48000','-ac','1','-f','s16le','-'])
    frames=struct.iter_unpack('<240h',data[:len(data)//480*480])
    runs=[]
    for t,frame in enumerate(frames):
        if sum(x*x for x in frame)<240*54*54:continue
        if not runs or t-runs[-1][1]>72:runs.append([t,t])
        runs[-1][1]=t
    assert len(runs)==2*len(ORDER), (path,runs)
    for i,(start,end) in enumerate(runs):
        block=data[max(0,start-7)*480:(end+12)*480]
        samples=struct.unpack('<%dh'%(len(block)//2),block)
        rms=math.sqrt(sum(v*v for v in samples)/len(samples))
        gain=min(3350/rms,24000/max(map(abs,samples)))
        raw=struct.pack('<%dh'%len(samples),*(round(x*gain) for x in samples))
        assert 600*96<len(raw)<3400*96
        mask=ORDER[i%len(ORDER)][0]
        yield 'cam-type-'+str(800+mask)+('-brief' if i>=len(ORDER) else '')+'.pcm',raw

if __name__=='__main__':
    _,female,male,dest=sys.argv
    tracks={prefix+k:b for prefix,path in (('',female),('danil_rus/',male)) for k,b in prepare(path)}
    archive(Path(dest),tracks)
