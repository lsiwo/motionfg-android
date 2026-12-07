"""Offline phase taper for a causally admitted reconstruction."""
import math


def blend(baseline, candidate, phase, reason, decode, encode):
    if len(baseline)!=len(candidate) or not math.isfinite(phase) or not 0<=phase<=1:
        raise ValueError('Invalid taper geometry or phase')
    if reason!='READY' or phase in (0,1):
        return baseline
    weight=16*(phase*(1-phase))**2
    if weight==1:
        return candidate
    return tuple(p if p==q else encode(tuple((1-weight)*x+weight*y
                    for x,y in zip(decode(p),decode(q))))
                 for p,q in zip(baseline,candidate))


def self_test():
    for maximum in (255,1023):
        a=((0,0,0),(maximum,0,0))
        b=((maximum,0,0),(maximum,0,0))
        decode=lambda p:tuple(v/maximum for v in p)
        encode=lambda p:tuple(round(v*maximum) for v in p)
        q=blend(a,b,.25,'READY',decode,encode)
        assert q[0]==(round(maximum*.5625),0,0)
        assert q[1]==a[1]
        assert blend(a,b,.75,'READY',decode,encode)==q
        assert blend(a,b,.5,'READY',decode,encode)==b
        assert blend(a,b,0.,'READY',decode,encode) is a
        assert blend(a,b,1.,'READY',decode,encode) is a
        assert blend(a,b,.5,'DIRECTION',decode,encode) is a
        for x,y,t in ((a,b,float('nan')),(a,b,1.1),(a,b[:1],.5)):
            try:blend(x,y,t,'READY',decode,encode)
            except ValueError:pass
            else:raise AssertionError('Invalid taper input accepted')
    print('RGB_CAUSAL_TAPER: 20 checks passed',flush=True)


if __name__=='__main__':self_test()
