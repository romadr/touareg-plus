"""Exercise the current Screen producer with isolated host libraries."""
from pathlib import Path
import os, subprocess, tempfile
ROOT = Path(__file__).resolve().parents[1]


def compile_mock(dest, sanitize=False):
    dest.parent.mkdir(exist_ok=True, parents=True)
    args = ['-fsanitize=address,undefined', '-fno-sanitize-recover=all'] if sanitize else []
    subprocess.run(['clang', '-Wall', '-Wextra', '-Werror', '-std=c99', '-DTP_HUD_FIXTURE',
                    *args, '-I', ROOT/'tests', '-I', ROOT/'src/video', '-I', ROOT/'src/video/hud',
                    ROOT/'src/video/hud/hud_screen.c',
                    ROOT/'tests/hud_mock.c', '-o', dest], check=True)


def live_test(folder):
    program=folder/'live'
    compile_mock(program, True)
    def trial(payload,mode='live',rc=0):
        r=subprocess.run([program,'live'],input=payload,capture_output=True,timeout=15,
                         env=dict(os.environ,MOCK_HUD=mode))
        assert r.returncode==rc and not r.stderr,(r.returncode,r.stderr,r.stdout[-200:])
        return r.stdout
    def packet(tile,words=()):
        return (b'T'+tile.to_bytes(3,'big')+bytes([len(words)])+
                b''.join(n.to_bytes(2,'big') for n in words))
    def nav(t,a=511,side=0):
        return 1<<17|t<<11|side<<9|a
    def split(turn,sign,words=()):
        raw=packet(turn,words)
        return b'S'+raw[1:4]+bytes([sign])+raw[4:]
    signs=[0,5,*range(10,161,10),*range(201,235)]
    p=trial(b''.join(packet(s) for s in signs)+b'Q')
    assert p.count(b'radar tile=')==52 and b'posted=52' in p
    redsigns=signs[1:18]+[201,203,206,207,208,209,210,211,212,213,216,217,218,*range(220,229),234]
    bluesigns=[0,202,205,214,215,232,233]
    trial(b''.join(packet(s) for s in redsigns)+b'Q','rededge')
    trial(b''.join(packet(s) for s in bluesigns)+b'Q','blueedge')
    trial(packet(nav(1))+b'Q','alpha_turn')
    print("PASS 40 red and 7 blue silhouettes without external white, gray secondary stroke and partial alpha")
    p=trial(packet(60)+b'F'*20+b'Q','red')
    assert p.count(b'radar tile=60 ')==1 and b'posted=21' in p
    p=trial(b''.join(packet(nav(t,511,side)) for side in (0,1) for t in range(1,54))+b'Q')
    assert p.count(b'guidance type=')==106 and b'posted=106' in p
    trial(packet(nav(6),[3,90,180,270,0])+b'Q','ring')
    trial(packet(nav(6,180))+b'Q','angled')
    words=[0,8]
    for j in reversed(range(8)):
        v=135 if j<2 else 180 if j<7 else 270
        words.extend([j,2 if j<2 else 0,v,int(j==1)])
        if j==1:words.append(180)
    p=trial(packet(nav(22),words)+b'Q','eight')
    assert b'lanes=8' in p
    angles=[i*24 for i in range(16)]
    words=[16,*angles,8]
    for j in range(8):words.extend([j,2,180,16,*angles])
    assert len(words)==178
    trial(b''.join(packet(nav(46,a),words) for a in range(0,361,45))+b'Q')
    trial(b''.join(split(0,s) for s in signs)+b'Q','right_half')
    turns=[nav(t,511,side) for side in (0,1) for t in range(1,54)]
    trial(b''.join(split(t,255) for t in turns)+split(nav(46),255,words)+b'Q','left_half')
    trial(b''.join(split(t,60) for t in turns)+split(nav(46),0,words)+b'Q','both_halves')
    trial(split(0,255)+b'FFFQ','clear_box')
    trial(b''.join(split(t,s)+split(t,255)+split(0,s)+split(0,255)
                   for t,s in zip(turns,signs))+b'Q','sequence')
    p=trial(split(nav(1),0)+split(nav(1),60)+b'F'*25+split(nav(1),60,[1,90,0])+b'Q','both_halves')
    assert p.count(b'guidance type=')==2 and b'posted=28' in p
    for bad in (b'S',split(0,235),split(0,11),split(0,60,[0,0]),split(60,0),split(nav(54),0)):
        assert b'posted=0' in trial(bad,rc=1)
    print('PASS 52 right signs, 106 left and paired turns, 8 lanes, blank hold, independent cache, invalid splits')
    for bad in (b'F',b'T',packet(nav(0)),packet(nav(54)),packet(nav(1,361)),packet(nav(22),[0,9]),
                packet(nav(1),[0,1,1,2,511,0]),packet(nav(3),[16,1]),packet(nav(2),[0,1,0,0,0,2,0,361]),
                packet(nav(1),[0]*179)):
        assert b'posted=0' in trial(bad,rc=1)
    assert subprocess.run([program,'59']).returncode==2
    print('PASS live Screen BGRA red, 78px diameter, four clear rows, all 52 signs and 53 types on both sides, 8 lanes, 178 words, repeats, invalid commands')


if __name__=='__main__':
    with tempfile.TemporaryDirectory() as tmp: live_test(Path(tmp))
