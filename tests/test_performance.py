"""Cross-clock join, restart, pause, CPU grouping and privacy in the offline report."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import sys
import tempfile
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'tools'))
from performance import report


def test_summary():
    rows=[
        '1010 TP25 perf=rx pid=1 start=1000 ms=1010 firstMs=10 idrMs=10 mode=0 frames=1 published=1 bytes=800 skipped=0 g100=0 cpuMs=10',
        '1100 TP25 perf=out pid=2 start=1050 ms=1100 firstMs=50 ready=1080 post=1 refresh=0 g100=0 g250=0 merged=0 decodeerr=0 bliterr=0 posterr=0 ringreset=0 cpuMs=3',
        '1700 TP25 layout request=58,33',
        '1800 TP25 layout reply=58,33 wanted=58,33 match=true afterRequestMs=100',
        '2000 TP25 perf=bind pid=2 start=1030 bindMs=500 wall=1530 starts=1 timeouts=0',
        '3000 TP25 layers rx=1 primary=false lvds=1 hold=58,33 vwVisible=0',
        '3050 TP25 perf=cpu sampleMs=15 navStartup=123/5',
        '3051 DZ1 replay fix private_location',
        '6050 TP25 perf=rx pid=1 start=1000 ms=6010 firstMs=10 idrMs=10 mode=0 frames=101 published=101 bytes=500800 skipped=0 g100=0 cpuMs=110',
        '6100 TP25 perf=out pid=2 start=1050 ms=6100 firstMs=50 ready=1080 post=91 refresh=10 g100=3 g250=1 merged=0 decodeerr=0 bliterr=0 posterr=0 ringreset=0 cpuMs=53',
        '7200 TP25 perf=rx pid=1 start=1000 ms=7100 firstMs=10 idrMs=10 mode=1 frames=103 published=101 bytes=550800 skipped=2 g100=0 cpuMs=115',
        '13050 TP25 perf=cpu sampleMs=15 navStartup=123/6',
        '13060 TP25 perf=rx pid=1 start=13000 ms=13050 firstMs=12 idrMs=30 mode=0 frames=3 published=3 bytes=1200 skipped=0 g100=0 cpuMs=131',
        '23050 TP25 perf=cpu sampleMs=14 navStartup=240/23',
    ]
    with tempfile.TemporaryDirectory() as d:
        path=Path(d)/'events.log'
        path.write_text(''.join(f'{row} seqNo={i+1}\n' for i,row in enumerate(rows))+'24000 TP25 perf=out pid=9\0')
        out=StringIO()
        with redirect_stdout(out):
            report(path)
    text=out.getvalue()
    for expected in ('cpuWindowS=10.0 cpuPct=10.0','fps=20.0 Mbps=0.8','fps=18.0 post=90 refresh=10',
                     'idr_window_ms n 1 p50 70','idr_post_ms n 1 p50 90','idr_request_ms n 1 p50 690',
                     'display.58,33.ackMs n 1 p50 100','cpu.CP.lvds1.vw0.navStartup'):
        assert expected in text,(expected,text)
    assert 'private_location' not in text and 'rx.paused' not in text
    print('PASS performance summary with distinct input/output, pauses, reconnect, CPU reset and truncated tail')


if __name__=='__main__':
    test_summary()
