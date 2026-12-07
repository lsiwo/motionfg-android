"""Deterministic, test-only layered effects in linear light (no motion oracle)."""
import math
import random

SCENES = ("transparent_layers", "emissive_particles")
REGIONS = ("background", "single_effect", "overlap")


def scene(name, w, h, seed, t, tr):
    if name not in SCENES or w < 16 or h < 16 or w*h > 4096 or not 0 <= t <= 1 or tr not in ("sRGB", "PQ"):
        raise ValueError("Invalid effect scene")
    rng = random.Random(seed)
    phase = rng.uniform(0, 2*math.pi)
    jitter = rng.uniform(-.035, .035)
    scale = 1. if tr == "sRGB" else .18
    particles = [[(0., 0., .065)] + [(rng.uniform(-.07, .07), rng.uniform(-.12, .12), rng.uniform(.032, .075))
                  for _ in range(5)] for _ in range(2)]
    colors = ((.95, .12, .035), (.035, .45, .96))
    centers = ((.28+.38*t, .5+jitter*(1-2*t)), (.72-.38*t, .5-jitter*(1-2*t)))

    def sample(x, y):
        u, v = x-.07*t, y+.025*t
        base = tuple(.17+.09*math.sin(23*u+11*v+phase+c*2.1) +
                     .035*math.cos(38*v-17*u+c) for c in range(3))
        strengths = []
        for k, (cx, cy) in enumerate(centers):
            if name == "transparent_layers":
                d = math.hypot((x-cx)/.22, (y-cy)/.27)
                alpha = .58*max(0., min(1., (1-d)*5))
                alpha *= .72+.28*math.cos(31*(x-cx)+15*(y-cy)+phase+k)
            else:
                alpha = 0.
                for ox, oy, radius in particles[k]:
                    d = math.hypot(x-cx-ox, y-cy-oy)/radius
                    alpha = max(alpha, max(0., 1-d*d)**2)
            strengths.append(alpha)
        color = list(base)
        for alpha, tint in zip(strengths, colors):
            for c in range(3):
                if name == "transparent_layers":
                    color[c] = color[c]*(1-alpha)+tint[c]*alpha
                else:
                    color[c] += alpha*tint[c]
        return tuple(min(1., max(0., c))*scale for c in color), strengths

    truth = []
    regions = {name: [] for name in REGIONS}
    for y in range(h):
        for x in range(w):
            samples = [sample((x+dx)/w, (y+dy)/h)
                       for dy in (.25, .75) for dx in (.25, .75)]
            truth.append(tuple(sum(s[0][c] for s in samples)/4 for c in range(3)))
            active = sum(sum(s[1][k] for s in samples)/4 >= .08 for k in range(2))
            regions[REGIONS[active]].append(y*w+x)
    return tuple(truth), {k: tuple(v) for k, v in regions.items()}


def self_test():
    for name in SCENES:
        for seed in (9101, 9102):
            for tr in ("sRGB", "PQ"):
                a = scene(name, 32, 24, seed, 0., tr)
                b = scene(name, 32, 24, seed, 1., tr)
                mid = scene(name, 32, 24, seed, .5, tr)
                assert a != b and mid != a and mid != b
                assert mid == scene(name, 32, 24, seed, .5, tr)
                for truth, regions in (a, b, mid):
                    assert len(truth) == 768
                    assert sorted(i for ids in regions.values() for i in ids) == list(range(768))
                    assert all(math.isfinite(c) and 0 <= c <= 1 for p in truth for c in p)
                    assert regions["background"] and regions["single_effect"]
                assert mid[1]["overlap"]
    print("RGB_EFFECTS_SCENE: deterministic truth, region partition and overlap checks passed")


if __name__ == "__main__":
    self_test()
