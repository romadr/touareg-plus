"""Build the offline WLAN country lookup from Natural Earth v5.1.2 GeoJSON.

Download ne_10m_admin_0_{map_units,disputed_areas}.geojson from
https://github.com/nvkelso/natural-earth-vector/tree/v5.1.2/geojson
into a private input folder, then run python3 tools/country_grid.py FOLDER.
Only fully interior cells are candidates. No runtime network or GIS library.
"""
from pathlib import Path
from hashlib import sha256
import json
import math
import struct
import sys
import zlib

SCALE=10
W,H=360*SCALE,180*SCALE
PINS={'map_units':'57da82be755f4afccd8f3b14251bb2752f5df1395f47d2d86f817470c4a48862',
      'disputed_areas':'9cafef8b7dfb6b164dc58f218f981f4ace9f716f6c03795d4c62d1ac9f3d50f5'}


def polygons(folder,part):
    data=(folder/('ne_10m_admin_0_'+part+'.geojson')).read_bytes()
    if sha256(data).hexdigest()!=PINS[part]:
        raise ValueError('Unexpected Natural Earth input: '+part)
    for f in json.loads(data)['features']:
        iso=f['properties']['ISO_A3']
        if part!='map_units' or len(iso)!=3 or not iso.isalpha() or not iso.isupper():
            iso='---'
        g=f['geometry']
        assert g['type'] in ('Polygon','MultiPolygon')
        for rings in ([g['coordinates']] if g['type']=='Polygon' else g['coordinates']):
            yield iso,rings


def raster(rows,edges,code,rings):
    # Even-odd fill for outer and inner rings. Independently discard every
    # cell touched by a segment, including islands smaller than a cell.
    spans={}
    for ring in rings:
        assert ring[0]==ring[-1]
        a,b=(ring[0][0]+180)*SCALE,(ring[0][1]+90)*SCALE
        for lon,lat in ring[1:]:
            c,d=(lon+180)*SCALE,(lat+90)*SCALE
            x,y,u,v=(a,b,c,d) if b<=d else (c,d,a,b)
            a,b=c,d
            for j in range(int(y),min(H,int(v)+1)):
                if y==v:
                    lo,hi=x,u
                else:
                    slope=(u-x)/(v-y)
                    lo=x+(max(y,j)-y)*slope
                    hi=x+(min(v,j+1)-y)*slope
                    if y<=j+.5<v:
                        spans.setdefault(j,[]).append(x+(j+.5-y)*slope)
                left=max(0,int(min(lo,hi)))
                right=min(W,1+int(max(lo,hi)))
                edges[j][left:right]=b'\1'*(right-left)
    for j,cuts in spans.items():
        cuts.sort()
        assert len(cuts)%2==0
        for a,b in zip(cuts[::2],cuts[1::2]):
            row=rows[j]
            for i in range(math.ceil(a-.5),math.ceil(b-.5)):
                row[i]=code if row[i] in (0,code) else 255


def grid(folder):
    rows=[bytearray(W) for _ in range(H)]
    edges=[bytearray(W) for _ in range(H)]
    codes={'---':255}
    for part in PINS:
        for iso,rings in polygons(folder,part):
            code=codes.setdefault(iso,len(codes))
            raster(rows,edges,code,rings)
    assert len(codes)<=255
    # Preserve at least one full neighbouring latitude cell and a comparable
    # longitude margin. Never guess near a border, disputed area or coastline.
    allowed=[bytearray(W) for _ in range(H)]
    for j in range(10*SCALE,170*SCALE):
        pad=math.ceil(.65/math.cos(math.radians((j+.5)/SCALE-90)))
        for i in range(pad,W-pad):
            code=rows[j][i]
            if code in (0,255):continue
            if all(edges[k].find(b'\1',i-pad,i+pad+1)==-1 for k in (j-1,j,j+1)):
                allowed[j][i]=code
    lookup={v:k for k,v in codes.items()}
    offsets=[]
    records=bytearray()
    for j,row in enumerate(allowed):
        offsets.append(len(records)//6)
        start=0
        for i in range(1,W+1):
            if i==W or row[i]!=row[start]:
                if row[start]:
                    iso=lookup[row[start]]
                    value=sum((ord(c)-65)*26**p for c,p in zip(iso,(2,1,0)))
                    records.extend(struct.pack('>HHH',start,i,value))
                start=i
    offsets.append(len(records)//6)
    result=b'TPC1'+struct.pack('>'+str(H+1)+'H',*offsets)+records
    print(len(result),'bytes, records',offsets[-1], 'CRC32',hex(zlib.crc32(result)),sha256(result).hexdigest())
    return result


if __name__=='__main__':
    dest=Path(__file__).resolve().parents[1]/'kit/country.grid'
    dest.write_bytes(grid(Path(sys.argv[1])))
