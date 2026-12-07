"""Offline endpoint selection and cut-time uncertainty fixtures."""
import math

CUT_PHASES=(.125,.375,.625,.875)
PHASES=(.25,.5,.75)


def select(a,b,baseline,phase,kind):
    if not math.isfinite(phase) or not 0<=phase<=1 or len(a)!=len(b) or len(a)!=len(baseline):
        raise ValueError('Invalid endpoint selection input')
    if kind not in ('CONTINUE','DUPLICATE','EXPOSURE_STEP','CUT_CANDIDATE'):
        raise ValueError('Unknown scene evidence')
    if phase==0:return a,'A'
    if phase==1:return b,'B'
    if kind=='CUT_CANDIDATE':return (a,'A') if phase<.5 else (b,'B')
    if kind in ('DUPLICATE','EXPOSURE_STEP'):return a,'A'
    return baseline,None


def truth(a,b,phase,cut_phase):
    """Evaluation only: the hidden step time is not an inference input."""
    if not 0<cut_phase<1 or not 0<=phase<=1 or len(a)!=len(b):
        raise ValueError('Invalid analytic cut')
    return a if phase<cut_phase else b


def self_test():
    for m in (255,1023):
        a=((m,0,0),);b=((0,m,0),);base=((m//2,m//2,0),)
        assert select(a,b,base,.25,'CUT_CANDIDATE')==(a,'A')
        assert select(a,b,base,.5,'CUT_CANDIDATE')==(b,'B')
        assert select(a,b,base,.75,'CUT_CANDIDATE')==(b,'B')
        assert select(a,b,base,.75,'EXPOSURE_STEP')==(a,'A')
        assert select(a,b,base,.75,'DUPLICATE')==(a,'A')
        assert select(a,b,base,.5,'CONTINUE')==(base,None)
        assert select(a,b,base,0.,'CONTINUE')==(a,'A')
        assert select(a,b,base,1.,'CONTINUE')==(b,'B')
        assert truth(a,b,.5,.375)==b and truth(a,b,.5,.625)==a
        old=[];nearest=[]
        for cut_phase in CUT_PHASES:
            old.append(sum(a!=truth(a,b,t,cut_phase) for t in PHASES))
            nearest.append(sum(select(a,b,base,t,'CUT_CANDIDATE')[0]!=truth(a,b,t,cut_phase) for t in PHASES))
        assert old==[3,2,1,0] and nearest==[1,0,1,2]
        for t,kind in ((float('nan'),'CONTINUE'),(.5,'UNKNOWN'),(1.1,'CUT_CANDIDATE')):
            try:select(a,b,base,t,kind)
            except ValueError:pass
            else:raise AssertionError('Invalid input accepted')
    print('RGB_CUT_TIMING: 26 fixture checks passed',flush=True)


if __name__=='__main__':self_test()
