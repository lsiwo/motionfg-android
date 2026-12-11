//! Optional bounded RGB fractional refinement. Coordinates use eighth-pixels.
use super::{Motion,prepare_rgb,RADIUS};

const GRID:i32=8;
#[derive(Clone,Copy,Debug,PartialEq)]
pub struct FractionalMotion {
    pub dx8:i32,
    pub dy8:i32,
    pub confidence:f64,
    pub reliability:f64,
}

// Exact bilinear RGB numerator, denominator 64; input coordinate must
// already be inside. Integer arithmetic retains RGB10 without quantization.
fn sample64(p:&[[u16;3]],w:usize,h:usize,x8:i32,y8:i32)->[i32;3] {
    let x=(x8/GRID) as usize;
    let y=(y8/GRID) as usize;
    let xx=(x+1).min(w-1);
    let yy=(y+1).min(h-1);
    let u=x8%GRID;
    let v=y8%GRID;
    let weights=[(GRID-u)*(GRID-v),u*(GRID-v),(GRID-u)*v,u*v];
    let ids=[y*w+x,y*w+xx,yy*w+x,yy*w+xx];
    let mut result=[0;3];
    for (id,weight) in ids.into_iter().zip(weights) {
        for c in 0..3 {result[c]+=i32::from(p[id][c])*weight;}
    }
    result
}

// A candidate can replace the incumbent only when its exact SAD is strictly smaller.
fn cost_below(a: &[[u16; 3]], b: &[[u16; 3]], w: usize, h: usize, x: i32, y: i32,
              dx8: i32, dy8: i32, limit: i32) -> Option<i32> {
    let (wi, hi) = (w as i32, h as i32);
    let (left, right) = ((-1).max(-x), 1.min(wi - 1 - x));
    let (top, bottom) = ((-1).max(-y), 1.min(hi - 1 - y));
    if dx8.abs() > RADIUS * GRID || dy8.abs() > RADIUS * GRID
        || (x + left) * GRID + dx8 < 0 || (x + right) * GRID + dx8 > (wi - 1) * GRID
        || (y + top) * GRID + dy8 < 0 || (y + bottom) * GRID + dy8 > (hi - 1) * GRID {
        return None;
    }
    let mut total = 0;
    for j in top..=bottom {
        for i in left..=right {
            let from = a[(y + j) as usize * w + (x + i) as usize];
            let to = sample64(b, w, h, (x + i) * GRID + dx8, (y + j) * GRID + dy8);
            for c in 0..3 {
                total += (64 * i32::from(from[c]) - to[c]).abs();
            }
            if total >= limit {
                return None;
            }
        }
    }
    Some(total)
}

fn best_offset(a: &[[u16; 3]], b: &[[u16; 3]], w: usize, h: usize, index: usize,
               seed: &Motion) -> (i32, i32) {
    let (x, y) = ((index % w) as i32, (index / w) as i32);
    let origin = (seed.dx * GRID, seed.dy * GRID);
    if seed.confidence == 0.0 {
        return origin;
    }
    let mut best = origin;
    let mut score = cost_below(a, b, w, h, x, y, best.0, best.1, i32::MAX)
        .expect("valid integer seed");
    if score == 0 {
        return best;
    }
    for (radius, step) in [(4, 2), (1, 1)] {
        let center = best;
        for j in -radius..=radius {
            for i in -radius..=radius {
                let (dx, dy) = (center.0 + i * step, center.1 + j * step);
                if (dx - origin.0).abs() > GRID || (dy - origin.1).abs() > GRID {
                    continue;
                }
                if let Some(lower) = cost_below(a, b, w, h, x, y, dx, dy, score) {
                    best = (dx, dy);
                    if lower == 0 {
                        return best;
                    }
                    score = lower;
                }
            }
        }
    }
    best
}

fn refine(a: &[[u16; 3]], b: &[[u16; 3]], w: usize, h: usize, base: &[Motion]) -> Vec<FractionalMotion> {
    base.iter().enumerate().map(|(index, seed)| {
        let (dx8, dy8) = best_offset(a, b, w, h, index, seed);
        FractionalMotion { dx8, dy8, confidence: seed.confidence, reliability: 0.0 }
    }).collect()
}

// Bilinear reverse flow and confidence on the endpoint grid. Geometry
// and confidence use the same support. No visibility/depth assumption.
fn reciprocal(field:&mut [FractionalMotion],other:&[FractionalMotion],w:usize,h:usize) {
    for (i,m) in field.iter_mut().enumerate() {
        let x8=(i%w) as i32*GRID+m.dx8;
        let y8=(i/w) as i32*GRID+m.dy8;
        if x8<0 || y8<0 || x8>(w as i32-1)*GRID || y8>(h as i32-1)*GRID {
            m.reliability=0.;continue;
        }
        let (x,y)=((x8/GRID) as usize,(y8/GRID) as usize);
        let (xx,yy)=((x+1).min(w-1),(y+1).min(h-1));
        let (u,v)=(x8%GRID,y8%GRID);
        let weights=[(GRID-u)*(GRID-v),u*(GRID-v),(GRID-u)*v,u*v];
        let ids=[y*w+x,y*w+xx,yy*w+x,yy*w+xx];
        let mut dx=0i32;
        let mut dy=0i32;
        let mut confidence=0.;
        for (id,q) in ids.into_iter().zip(weights) {
            dx+=q*other[id].dx8;
            dy+=q*other[id].dy8;
            confidence+=f64::from(q)*other[id].confidence/64.;
        }
        let ex=f64::from(64*m.dx8+dx)/512.;
        let ey=f64::from(64*m.dy8+dy)/512.;
        m.reliability=(m.confidence*confidence/(1.+ex*ex+ey*ey)).clamp(0.,1.);
    }
}

pub fn prepare_rgb_fractional(a:&[[u16;3]],b:&[[u16;3]],w:usize,h:usize,maximum:u16)
    ->Result<(Vec<FractionalMotion>,Vec<FractionalMotion>),&'static str> {
    let (f,r)=prepare_rgb(a,b,w,h,maximum)?;
    let mut f=refine(a,b,w,h,&f);
    let mut r=refine(b,a,w,h,&r);
    reciprocal(&mut f,&r,w,h);
    reciprocal(&mut r,&f,w,h);
    Ok((f,r))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn exact_subpixel_and_cost_guard() {
        let (w,h)=(16usize,12usize);
        let b:Vec<[u16;3]>=(0..w*h).map(|i| {
            let v=((i*73+i*i*19)%251) as u16;
            [4*v,1000-4*v,4*v]
        }).collect();
        let a:Vec<[u16;3]>=(0..w*h).map(|i| {
            let x=((i%w) as i32*8+3).min((w as i32-1)*8);
            let y=((i/w) as i32*8+2).min((h as i32-1)*8);
            sample64(&b,w,h,x,y).map(|v|((v+32)/64) as u16)
        }).collect();
        // Direct fixture has independently declared +3/8,+2/8 displacement.
        let seed=vec![Motion{dx:0,dy:0,confidence:1.,reliability:1.};w*h];
        let field=refine(&a,&b,w,h,&seed);
        let center=field[5*w+5];
        assert_eq!((center.dx8,center.dy8),(3,2));
        for (i,m) in field.iter().enumerate() {
            let (x,y)=((i%w) as i32,(i/w) as i32);
            let exact = cost_below(&a, &b, w, h, x, y, m.dx8, m.dy8, i32::MAX).unwrap();
            assert!(exact <= cost_below(&a, &b, w, h, x, y, 0, 0, i32::MAX).unwrap());
            assert_eq!(cost_below(&a, &b, w, h, x, y, m.dx8, m.dy8, exact), None);
            assert_eq!(cost_below(&a, &b, w, h, x, y, m.dx8, m.dy8, exact + 1), Some(exact));
        }
        let (f,r)=prepare_rgb_fractional(&a,&b,w,h,1023).unwrap();
        let (rr,ff)=prepare_rgb_fractional(&b,&a,w,h,1023).unwrap();
        assert_eq!(f,ff);assert_eq!(r,rr);
        assert!(f.iter().chain(&r).all(|m| (0.0..=1.0).contains(&m.reliability)));
    }
    #[test]
    fn ambiguous_and_invalid() {
        let a=vec![[1023,0,900];9];
        let (f,r)=prepare_rgb_fractional(&a,&a,3,3,1023).unwrap();
        assert_eq!(f,r);
        assert!(f.iter().all(|m|m.dx8==0 && m.dy8==0 && m.reliability==0.));
        assert!(prepare_rgb_fractional(&a,&a,3,3,255).is_err());
    }
}
