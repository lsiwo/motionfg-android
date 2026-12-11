#!/usr/bin/env python3
"""Inspect Android JNI ELF artifacts; no execution or device support claim."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
import subprocess

ABIS={"arm64-v8a":(2,183),"armeabi-v7a":(1,40),"x86_64":(2,62),"x86":(1,3)}
EXPORTS={"Java_dev_lsiwo_motionfg_EngineNativeMotionReference_abiVersion",
         "Java_dev_lsiwo_motionfg_EngineNativeMotionReference_solveTrajectory"}
ALLOWED={"libc.so","libm.so","libdl.so","liblog.so","libandroid.so"}
NAME="libmotionfg_motion_jni.so"


def require(ok,message):
    if not ok: raise ValueError(message)


def elf_info(data,abi):
    cls,machine=ABIS[abi]
    require(len(data)>=64 and data[:4]==b"\x7fELF" and data[4:7]==bytes((cls,1,1)),"ELF class/endian/version")
    typ,actual,version=struct.unpack_from("<HHI",data,16)
    require((typ,actual,version)==(3,machine,1),"ELF type/machine/version")
    if cls==2:
        phoff=struct.unpack_from("<Q",data,32)[0]
        ents,num=struct.unpack_from("<HH",data,54)
        fmt="<IIQQQQQQ"
    else:
        phoff=struct.unpack_from("<I",data,28)[0]
        ents,num=struct.unpack_from("<HH",data,42)
        fmt="<IIIIIIII"
    require(ents==struct.calcsize(fmt) and 0<num<=128 and phoff+ents*num<=len(data),"program header geometry")
    alignments=[]
    dynamic=False
    for i in range(num):
        p=struct.unpack_from(fmt,data,phoff+i*ents)
        if p[0]==2: dynamic=True
        if p[0]!=1: continue
        off,addr,filesz,memsz,align=(p[2],p[3],p[5],p[6],p[7]) if cls==2 else (p[1],p[2],p[4],p[5],p[7])
        require(filesz<=memsz and off+filesz<=len(data),"load segment bounds")
        require(align>= (16384 if cls==2 else 4096) and align&(align-1)==0 and off%align==addr%align,"load segment alignment")
        alignments.append(align)
    require(alignments and dynamic,"missing load/dynamic segments")
    return {"elf_bits":64 if cls==2 else 32,"machine":machine,"min_load_alignment":min(alignments)}


def output(tool,*args):
    return subprocess.run([str(tool),*map(str,args)],capture_output=True,text=True,check=True,timeout=30).stdout


def inspect(root,tools):
    records=[]
    require({p.parent.name for p in root.glob("*/"+NAME)}==set(ABIS),"ABI set mismatch")
    for abi in ABIS:
        path=root/abi/NAME
        data=path.read_bytes()
        require(0<len(data)<=32*1024*1024,"library size")
        info=elf_info(data,abi)
        symbols=output(tools/"llvm-nm","--dynamic","--defined-only","--format=posix",path)
        exported={line.split()[0] for line in symbols.splitlines() if line.strip()}
        require(exported==EXPORTS,f"{abi}: unexpected exports {exported}")
        dynamic=output(tools/"llvm-readelf","--dynamic",path)
        needed=set(re.findall(r"\(NEEDED\).*?\[([^]]+)\]",dynamic))
        soname=re.findall(r"\(SONAME\).*?\[([^]]+)\]",dynamic)
        require(soname==[NAME] and "libc.so" in needed and needed<=ALLOWED,f"{abi}: dynamic contract {needed}, {soname}")
        require(not re.search(r"\((?:TEXTREL|RPATH|RUNPATH)\)",dynamic),"forbidden dynamic tag")
        records.append({"abi":abi,**info,"bytes":len(data),"sha256":hashlib.sha256(data).hexdigest(),"needed":sorted(needed),"exports":sorted(exported)})
    return records


def self_test():
    checks=0
    for abi,(cls,machine) in ABIS.items():
        data=bytearray(256)
        data[:7]=b"\x7fELF"+bytes((cls,1,1))
        struct.pack_into("<HHI",data,16,3,machine,1)
        if cls==2:
            struct.pack_into("<Q",data,32,64)
            struct.pack_into("<HH",data,54,56,2)
            struct.pack_into("<IIQQQQQQ",data,64,1,5,0,0,0,256,256,16384)
            struct.pack_into("<IIQQQQQQ",data,120,2,6,0,0,0,0,0,8)
            align_offset=112
        else:
            struct.pack_into("<I",data,28,64)
            struct.pack_into("<HH",data,42,32,2)
            struct.pack_into("<IIIIIIII",data,64,1,0,0,0,256,256,5,4096)
            struct.pack_into("<IIIIIIII",data,96,2,0,0,0,0,0,6,4)
            align_offset=92
        require(elf_info(data,abi)["machine"]==machine,"positive fixture")
        checks+=1
        for offset in (0,4,18,align_offset+1):
            bad=bytearray(data);bad[offset]^=1
            try: elf_info(bad,abi)
            except ValueError: checks+=1
            else: raise AssertionError(f"bad fixture accepted: {abi}/{offset}")
    print(f"ANDROID_NATIVE_ELF: {checks} synthetic header/segment checks passed")


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--self-test",action="store_true")
    p.add_argument("--root",type=Path)
    p.add_argument("--tools",type=Path)
    a=p.parse_args()
    if a.self_test:self_test()
    if a.root and a.tools:
        result=inspect(a.root,a.tools)
        (a.root/"manifest.json").write_text(json.dumps({"schema":1,"api":34,"status":"cross-built-elf-only","libraries":result},indent=2)+"\n",encoding="utf-8")
        print("ANDROID_NATIVE_ELF",json.dumps(result,sort_keys=True))
    elif a.root or a.tools or not a.self_test:p.error("Use --self-test or --root and --tools")

if __name__=="__main__":main()
