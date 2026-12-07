#!/usr/bin/env python3
"""Compare the bounded Java analytic RGB reconstruction with the Python reference."""
import argparse
from pathlib import Path
import struct
import subprocess

import motionfg_rgb_coverage as cov
import motionfg_rgb_trajectory as trajectory
import motionfg_rgb_hybrid as hybrid
from motionfg_rgb_temporal_aa import TRANSFERS, MAX_CODE, rgb_encode

def pixels(frame):
    return b"".join(struct.pack(">HHH",*p) for p in frame)

def run(binary,classes):
    frames=[]
    w,h=48,40
    for tr in TRANSFERS:
        pairs=[]
        for seed in range(cov.SEED+8100,cov.SEED+8103):
            scene=cov.SCENES[seed%len(cov.SCENES)]
            pairs.append(tuple(tuple(rgb_encode(p,tr) for p in cov.scene(scene,w,h,seed,t,tr)) for t in (0.,1.)))
        for seed in (6901,6902,6903):
            a,b,_=hybrid.mixed(w,h,tr,seed)
            pairs.append((a,b))
        for a,b in pairs:
            pair=trajectory.prepare(a,b,w,h,tr,binary)
            field=b"".join(struct.pack(">iidd",*m,r) for ms,rs in ((pair[5],pair[7]),(pair[6],pair[8])) for m,r in zip(ms,rs))
            for t in cov.PHASES:
                expected=cov.render(pair,None,t,"baseline")
                frames.append(struct.pack(">IIId",w,h,MAX_CODE[tr],t)+pixels(a)+pixels(b)+field+pixels(expected))
    assert len(frames)==36
    subprocess.run(["java","-cp",str(classes),"dev.lsiwo.motionfg.EngineRgbReconstructionReferenceTest","--parity"],
                   input=struct.pack(">I",len(frames))+b"".join(frames),check=True,timeout=60)

if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--binary",required=True,type=Path)
    p.add_argument("--classes",required=True,type=Path)
    a=p.parse_args()
    run(a.binary,a.classes)
