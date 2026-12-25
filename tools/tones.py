"""Generate the accent profile at 48 kHz without changing scheduler timings."""
import math, struct

# total ms, target RMS relative to Звонкий, (onset ms, length ms, Hz)
NOTES={
    'beep':(149,7303,[(0,149,1865)]),
    'double_beep':(228,5112,[(0,88,1480),(137,88,1480)]),
    'alert':(340,3780,[(0,83,1109),(100,81,1480),(198,133,2217)])
}

def accent(name):
    length,base,notes=NOTES[name]
    samples=[0.]*(length*48)
    for start,duration,hz in notes:
        for i in range(48*duration):
            t=i/48
            phase=math.tau*hz*i/48000
            envelope=min(1,t/5,(duration-t)/10)*(1-0.18*t/duration)
            samples[start*48+i]=envelope*(math.sin(phase)+0.2*math.sin(phase*2))
    gain=1.5*base/math.sqrt(sum(x*x for x in samples)/len(samples))
    return struct.pack('<%dh'%len(samples),*(round(x*gain) for x in samples))
