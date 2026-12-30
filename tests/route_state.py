"""Exercise the real C11 decoder, route cache and text publisher on a host.
Only complete recorded 5201/5202 messages can be supplied, as hex on stdin."""
from pathlib import Path
from tempfile import TemporaryDirectory
import subprocess,sys
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'tools'))
from guidance import ROOT,FRAME,ROUTE,sources

def compile_test(tree):
    sources(tree)
    body=(tree/'donor/src/dio_manager_preload.c').read_text()
    state=body[body.index('#define PPS_RG_PATH'):body.index('/* write_be16 / read_be16')]
    state=state.replace('/tmp/cluster_cp.state','cluster_cp.state')
    (tree/'state.c').write_text('''#include "rgd_tlv.h"
#include "pps_writer.h"
#define log_msg(...)
'''+state)
    (tree/'writer.c').write_text('''#include <stdio.h>
#include <unistd.h>
int short_write;
static ssize_t test_write(int fd, const void *buf, size_t count) {
    return write(fd, buf, short_write && count ? count - 1 : count);
}
#define write test_write
#include "pps_writer.c"
''')
    subprocess.run(['cc','-std=gnu99','-pthread','-I.', '-I',FRAME,'-I',ROUTE, ROOT/'tests/route_state.c',
        ROUTE/'rgd_tlv.c','writer.c',FRAME/'logging.c','-ldl','-o','check'],cwd=tree,check=True)

if __name__=='__main__':
    with TemporaryDirectory() as tmp:
        compile_test(Path(tmp))
        subprocess.run(['./check',*sys.argv[1:]],cwd=tmp,check=True)
