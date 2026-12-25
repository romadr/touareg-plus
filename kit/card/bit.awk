# Read one bit from the offset-prefixed hexadecimal dump of pc.
# Do not parse the ASCII column and do not accept truncated blocks.
BEGIN { offset=0; hex="0123456789ABCDEF"; value=-1 }
{
    if(toupper($1)!=sprintf("%08X:",offset))exit 2
    chars=substr($0,12,47)
    sub(/[ ]+$/,"",chars)
    count=split(chars,octet,/ +/)
    if(count<1 || count>16)exit 2
    for(i=1;i<=count;i++){
        b=toupper(octet[i])
        if(b!~/^[0-9A-F][0-9A-F]$/)exit 2
        if(offset==pos){
            byte=16*(index(hex,substr(b,1,1))-1)+index(hex,substr(b,2,1))-1
            value=int(byte/(2^bit))%2
        }
        offset++
    }
}
END { if(offset!=expected || value<0)exit 2; print value }
