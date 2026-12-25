"""Generate only a Cm_0409 delta from the owner's original P2869 resource."""
from io import BytesIO
from pathlib import Path
from struct import pack_into, unpack_from
from zipfile import ZipFile
from zlib import crc32

ENTRY = 'Cm_0409.jxe'
# Instructions in createSkinValues. Coordinates are relative to the application area.
FIELDS = ((10310, 'H',592,752),(10317,'H',245,8),(10324,'B',72,4),(10330,'H',1152,1664))

def derive(stock):
    if len(stock)!=18870 or crc32(stock)!=0x67ab65b2:
        raise ValueError('Unknown CarPlay view, requires unmodified P2869')
    out=bytearray(stock)
    for pos,fmt,old,new in FIELDS:
        assert unpack_from('<'+fmt,stock,pos)==(old,)
        pack_into('<'+fmt,out,pos,new)
    # Hide the two surrounding stock frames. The dynamic canvas is a separate widget.
    for pos in (11750,12001):
        assert out[pos]==255
        out[pos]=0
    with ZipFile(BytesIO(stock)) as z:
        info=z.getinfo('rom.classes')
        assert info.compress_type==0 and info.header_offset==0
        start=stock.index(z.read(info))
        checksum=crc32(out[start:start+info.file_size])
        for pos in (14,z.start_dir+16):
            assert unpack_from('<I',out,pos)==(info.CRC,)
            pack_into('<I',out,pos,checksum)
    with ZipFile(BytesIO(out)) as z:
        assert z.testzip() is None
    diff=['entry %s %d %08x %08x'%(ENTRY,len(stock),crc32(stock),crc32(out))]
    diff += ['%d %02x %02x'%(p,x,y) for p,(x,y) in enumerate(zip(stock,out)) if x!=y]
    return ('\n'.join(diff)+'\n').encode('ascii')

if __name__=='__main__':
    import sys
    with ZipFile(sys.argv[1]) as z:
        expected=derive(z.read(ENTRY))
    path=Path(__file__).resolve().parents[1]/'kit/card/carplay.patch'
    if '--write' in sys.argv:path.write_bytes(expected)
    assert path.read_bytes()==expected
    print('PASS 1664x752 centered at (8,4), valid inner CRC, no Android Auto delta')
