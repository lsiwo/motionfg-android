#![forbid(unsafe_code)]

//! Bounded CPU dense motion reference. Same integer SAD and tie semantics
//! as tools/motionfg_neural_fg.py; no renderer, JNI or GPU assumptions.

pub mod fractional;
pub mod pyramid;
pub mod hybrid;
pub mod local;
pub mod trajectory;

pub const MAX_PIXELS: usize = 4096;
const RADIUS: i32 = 4;
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Motion {
    pub dx: i32,
    pub dy: i32,
    pub confidence: f64,
    pub reliability: f64,
}

pub fn dimensions(w: usize, h: usize) -> Result<usize, &'static str> {
    let n = w.checked_mul(h).ok_or("dimension overflow")?;
    if w == 0 || h == 0 || n > MAX_PIXELS {
        return Err("unsupported frame dimensions");
    }
    Ok(n)
}

fn unit(v: f64) -> f64 {
    v.clamp(0.0, 1.0)
}

fn match_field(a: &[u8], b: &[u8], w: usize, h: usize) -> Vec<Motion> {
    let (wi, hi) = (w as i32, h as i32);
    let mut field = Vec::with_capacity(a.len());
    for y in 0..hi {
        for x in 0..wi {
            let (left, right) = ((-1).max(-x), 1.min(wi - 1 - x));
            let (top, bottom) = ((-1).max(-y), 1.min(hi - 1 - y));
            let mut support = [(0i32, 0i32, 0u8); 9];
            let mut n = 0usize;
            for j in top..=bottom {
                for i in left..=right {
                    support[n] = (i, j, a[(y+j) as usize*w+(x+i) as usize]);
                    n += 1;
                }
            }
            let support = &support[..n];
            let average = support.iter().map(|s| f64::from(s.2)).sum::<f64>() / n as f64;
            let variance = support.iter().map(|s| {
                let d = f64::from(s.2) - average;
                d*d
            }).sum::<f64>() / n as f64;
            // Each valid candidate has the same support size. Integer sum
            // comparison is exactly equivalent to mean SAD ordering.
            let mut best = (i32::MAX, i32::MAX, 0i32, 0i32);
            let mut second = i32::MAX;
            for dy in -RADIUS..=RADIUS {
                for dx in -RADIUS..=RADIUS {
                    if x+dx+left < 0 || x+dx+right >= wi ||
                       y+dy+top < 0 || y+dy+bottom >= hi {
                        continue;
                    }
                    let mut sum = 0i32;
                    for &(i,j,v) in support {
                        let target = b[(y+dy+j) as usize*w+(x+dx+i) as usize];
                        sum += (i32::from(v)-i32::from(target)).abs();
                    }
                    let key = (sum, dx*dx+dy*dy, dx, dy);
                    if key < best {
                        second = second.min(best.0);
                        best = key;
                    } else {
                        second = second.min(sum);
                    }
                }
            }
            let cost = f64::from(best.0)/n as f64;
            let margin = if second == i32::MAX {0.0} else {
                (f64::from(second)/n as f64-cost).max(0.0)
            };
            let confidence = unit(variance/256.0)*unit(margin/12.0)*unit(1.0-cost/48.0);
            field.push(Motion { dx:best.2, dy:best.3, confidence, reliability:0.0 });
        }
    }
    field
}

fn reciprocal(field: &mut [Motion], other: &[Motion], w: usize, h: usize) {
    for (i, m) in field.iter_mut().enumerate() {
        let x = (i%w) as i32 + m.dx;
        let y = (i/w) as i32 + m.dy;
        if x < 0 || y < 0 || x >= w as i32 || y >= h as i32 {
            m.reliability=0.0;
            continue;
        }
        let r = other[y as usize*w+x as usize];
        let (dx,dy) = (m.dx+r.dx, m.dy+r.dy);
        m.reliability=m.confidence*r.confidence/f64::from(1+dx*dx+dy*dy);
    }
}

pub fn prepare(a: &[u8], b: &[u8], w: usize, h: usize)
    -> Result<(Vec<Motion>, Vec<Motion>), &'static str> {
    let n = dimensions(w,h)?;
    if a.len()!=n || b.len()!=n { return Err("frame size mismatch"); }
    let mut f = match_field(a,b,w,h);
    let mut r = match_field(b,a,w,h);
    reciprocal(&mut f,&r,w,h);
    reciprocal(&mut r,&f,w,h);
    Ok((f,r))
}

/// Full RGB signal matching, retaining native 8/10-bit codes. A common
/// displacement and mean absolute channel cost prevent luma-only ambiguity.
/// Confidence uses mean per-channel spatial variance, not channel variance
/// within a single pixel (a uniform saturated patch has no motion evidence).
fn match_rgb(a: &[[u16;3]], b: &[[u16;3]], w: usize, h: usize, maximum:u16) -> Vec<Motion> {
    let (wi,hi)=(w as i32,h as i32);
    let scale=255.0/f64::from(maximum);
    let mut field=Vec::with_capacity(a.len());
    for y in 0..hi {
        for x in 0..wi {
            let (left,right)=((-1).max(-x),1.min(wi-1-x));
            let (top,bottom)=((-1).max(-y),1.min(hi-1-y));
            let mut support=[(0i32,0i32,[0u16;3]);9];
            let mut n=0usize;
            for j in top..=bottom {
                for i in left..=right {
                    support[n]=(i,j,a[(y+j) as usize*w+(x+i) as usize]);
                    n+=1;
                }
            }
            let support=&support[..n];
            let mut variance=0.;
            for c in 0..3 {
                let average=support.iter().map(|s|f64::from(s.2[c])).sum::<f64>()/n as f64;
                variance+=support.iter().map(|s| {
                    let d=f64::from(s.2[c])-average; d*d
                }).sum::<f64>()/n as f64;
            }
            variance=variance*scale*scale/3.;
            let mut best=(i32::MAX,i32::MAX,0i32,0i32);
            let mut second=i32::MAX;
            for dy in -RADIUS..=RADIUS {
                for dx in -RADIUS..=RADIUS {
                    if x+dx+left<0 || x+dx+right>=wi || y+dy+top<0 || y+dy+bottom>=hi {continue;}
                    let mut sum=0i32;
                    for &(i,j,v) in support {
                        let target=b[(y+dy+j) as usize*w+(x+dx+i) as usize];
                        for c in 0..3 {sum+=(i32::from(v[c])-i32::from(target[c])).abs();}
                    }
                    let key=(sum,dx*dx+dy*dy,dx,dy);
                    if key<best {second=second.min(best.0);best=key;}
                    else {second=second.min(sum);}
                }
            }
            let cost=f64::from(best.0)*scale/(3*n) as f64;
            let margin=if second==i32::MAX {0.} else {
                (f64::from(second)*scale/(3*n) as f64-cost).max(0.)
            };
            let confidence=unit(variance/256.)*unit(margin/12.)*unit(1.-cost/48.);
            field.push(Motion{dx:best.2,dy:best.3,confidence,reliability:0.});
        }
    }
    field
}

pub fn prepare_rgb(a:&[[u16;3]],b:&[[u16;3]],w:usize,h:usize,maximum:u16)
    -> Result<(Vec<Motion>,Vec<Motion>), &'static str> {
    let n=dimensions(w,h)?;
    if !matches!(maximum,255|1023) || a.len()!=n || b.len()!=n
        || a.iter().chain(b).any(|p|p.iter().any(|&v|v>maximum)) {
        return Err("invalid RGB frame contract");
    }
    let mut f=match_rgb(a,b,w,h,maximum);
    let mut r=match_rgb(b,a,w,h,maximum);
    reciprocal(&mut f,&r,w,h);
    reciprocal(&mut r,&f,w,h);
    Ok((f,r))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn rgb_contract() {
        let (w,h)=(16usize,12usize);
        let a:Vec<[u16;3]>=(0..w*h).map(|i| {
            let v=((i*73+i*i*19)%251) as u16;
            [4*v,1000-4*v,4*v]
        }).collect();
        let b:Vec<[u16;3]>=(0..w*h).map(|i|a[i/w*w+(i%w).saturating_sub(2)]).collect();
        let (f,r)=prepare_rgb(&a,&b,w,h,1023).unwrap();
        assert_eq!((f[5*w+5].dx,f[5*w+5].dy),(2,0));
        assert_eq!((r[5*w+7].dx,r[5*w+7].dy),(-2,0));
        assert!(f[5*w+5].confidence>0.);
        let flat=vec![[1023,0,500];w*h];
        let (f,r)=prepare_rgb(&flat,&flat,w,h,1023).unwrap();
        assert_eq!(f,r);
        assert!(f.iter().all(|m|m.dx==0 && m.dy==0 && m.confidence==0.));
        assert!(prepare_rgb(&a,&b,w,h,255).is_err());
        assert!(prepare_rgb(&a,&b,w,h,1024).is_err());
    }
    #[test]
    fn rgb_grayscale_equivalence() {
        let (w,h)=(9usize,7usize);
        let a:Vec<u8>=(0..w*h).map(|i|((i*73+i*i*19)%251) as u8).collect();
        let b:Vec<u8>=(0..w*h).map(|i|a[i/w*w+(i%w).saturating_sub(1)]).collect();
        let rgb=|p:&[u8]|p.iter().map(|&v|[u16::from(v);3]).collect::<Vec<_>>();
        let (f,r)=prepare(&a,&b,w,h).unwrap();
        let (cf,cr)=prepare_rgb(&rgb(&a),&rgb(&b),w,h,255).unwrap();
        for (lhs,rhs) in f.iter().chain(&r).zip(cf.iter().chain(&cr)) {
            assert_eq!((lhs.dx,lhs.dy),(rhs.dx,rhs.dy));
            assert!((lhs.confidence-rhs.confidence).abs()<2e-12);
            assert!((lhs.reliability-rhs.reliability).abs()<2e-12);
        }
    }
    #[test]
    fn rejects_invalid() {
        assert!(prepare(&[],&[],0,1).is_err());
        assert!(prepare(&[0],&[0],usize::MAX,2).is_err());
        assert!(prepare(&[0],&[0],65,65).is_err());
        assert!(prepare(&[0],&[],1,1).is_err());
    }
    #[test]
    fn flat_and_singleton() {
        for (w,h) in [(1,1),(1,8),(8,1),(8,8)] {
            let a=vec![42;w*h];
            let (f,r)=prepare(&a,&a,w,h).unwrap();
            assert_eq!(f,r);
            assert!(f.iter().all(|m| m.dx==0 && m.dy==0
                && m.confidence==0.0 && m.reliability==0.0));
        }
    }
    #[test]
    fn bounded_edge_and_reciprocity() {
        let (w,h): (usize,usize)=(64,64);
        let a:Vec<u8>=(0..w*h).map(|i| ((i*73+i*i*19)%251) as u8).collect();
        let b:Vec<u8>=(0..w*h).map(|i| a[i/w*w+(i%w).saturating_sub(4)]).collect();
        let (f,r)=prepare(&a,&b,w,h).unwrap();
        let (swapped_r,swapped_f)=prepare(&b,&a,w,h).unwrap();
        assert_eq!(f,swapped_f);
        assert_eq!(r,swapped_r);
        for field in [&f,&r] {
            for (i,m) in field.iter().enumerate() {
                let x=(i%w) as i32;
                let y=(i/w) as i32;
                assert!((-RADIUS..=RADIUS).contains(&m.dx));
                assert!((-RADIUS..=RADIUS).contains(&m.dy));
                assert!(x+m.dx>=0 && x+m.dx<w as i32);
                assert!(y+m.dy>=0 && y+m.dy<h as i32);
                assert!((0.0..=1.0).contains(&m.confidence));
                assert!((0.0..=1.0).contains(&m.reliability));
            }
        }
        assert_eq!((f[32*w+32].dx,f[32*w+32].dy),(4,0));
    }
    #[test]
    fn translated_texture() {
        let (w,h): (usize,usize)=(16,12);
        let a:Vec<u8>=(0..w*h).map(|i| ((i*73+i*i*19)%251) as u8).collect();
        let b:Vec<u8>=(0..w*h).map(|i| a[i/w*w+(i%w).saturating_sub(1)]).collect();
        let (f,r)=prepare(&a,&b,w,h).unwrap();
        let m=f[5*w+5];
        assert_eq!((m.dx,m.dy),(1,0));
        assert_eq!((r[5*w+6].dx,r[5*w+6].dy),(-1,0));
        assert!(m.reliability>0.0 && m.reliability<=1.0);
    }
}
