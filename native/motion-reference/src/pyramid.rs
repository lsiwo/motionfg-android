//! Three-level RGB integer motion candidate. Original solver remains intact.
use super::{dimensions,match_rgb,reciprocal,unit,Motion};
pub const MAX_RADIUS:i32=16;

fn downsample(p:&[[u16;3]],w:usize,h:usize)->(Vec<[u16;3]>,usize,usize) {
    let (nw,nh)=((w+1)/2,(h+1)/2);
    let mut out=Vec::with_capacity(nw*nh);
    for y in 0..nh {for x in 0..nw {
        let mut sum=[0u32;3];let mut n=0u32;
        for yy in 2*y..(2*y+2).min(h) {for xx in 2*x..(2*x+2).min(w) {
            for c in 0..3 {sum[c]+=u32::from(p[yy*w+xx][c]);}
            n+=1;
        }}
        out.push(sum.map(|v|((v+n/2)/n) as u16));
    }}
    (out,nw,nh)
}

// Search the original radius-four square plus a small square around a
// supported coarse prediction. All costs use the same full-resolution
// source footprint. A prediction never removes a baseline candidate.
fn expand(a:&[[u16;3]],b:&[[u16;3]],w:usize,h:usize,maximum:u16,
          coarse:&[Motion],cw:usize,ch:usize,limit:i32)->Vec<Motion> {
    let scale=255./f64::from(maximum);
    let (wi,hi)=(w as i32,h as i32);
    let mut out=Vec::with_capacity(w*h);
    for y in 0..hi {for x in 0..wi {
        let (left,right)=((-1).max(-x),1.min(wi-1-x));
        let (top,bottom)=((-1).max(-y),1.min(hi-1-y));
        let mut support=Vec::with_capacity(9);
        for j in top..=bottom {for i in left..=right {
            support.push((i,j,a[(y+j) as usize*w+(x+i) as usize]));
        }}
        let n=support.len() as f64;
        let mut variance=0.;
        for c in 0..3 {
            let avg=support.iter().map(|s|f64::from(s.2[c])).sum::<f64>()/n;
            variance+=support.iter().map(|s|{let d=f64::from(s.2[c])-avg;d*d}).sum::<f64>()/n;
        }
        variance=variance*scale*scale/3.;
        let mut offsets=Vec::with_capacity(181);
        for dy in -4..=4 {for dx in -4..=4 {offsets.push((dx,dy));}}
        // Include neighboring coarse cells to reduce motion-boundary aliasing.
        let (cx,cy)=(x as usize/2,y as usize/2);
        for yy in cy.saturating_sub(1)..=(cy+1).min(ch-1) {
            for xx in cx.saturating_sub(1)..=(cx+1).min(cw-1) {
                let m=coarse[yy*cw+xx];
                if m.confidence<=0. {continue;}
                for dy in -1..=1 {for dx in -1..=1 {
                    offsets.push((2*m.dx+dx,2*m.dy+dy));
                }}
            }
        }
        offsets.sort_unstable();offsets.dedup();
        let mut best=(i32::MAX,i32::MAX,0,0);
        let mut second=i32::MAX;
        for (dx,dy) in offsets {
            if dx.abs()>limit || dy.abs()>limit || x+dx+left<0 || x+dx+right>=wi
                || y+dy+top<0 || y+dy+bottom>=hi {continue;}
            let mut sum=0;
            for &(i,j,p) in &support {
                let q=b[(y+dy+j) as usize*w+(x+dx+i) as usize];
                for c in 0..3 {sum+=(i32::from(p[c])-i32::from(q[c])).abs();}
            }
            let key=(sum,dx*dx+dy*dy,dx,dy);
            if key<best {second=second.min(best.0);best=key;}
            else {second=second.min(sum);}
        }
        let cost=f64::from(best.0)*scale/(3.*n);
        let margin=if second==i32::MAX {0.} else {
            (f64::from(second)*scale/(3.*n)-cost).max(0.)
        };
        let confidence=unit(variance/256.)*unit(margin/12.)*unit(1.-cost/48.);
        out.push(Motion{dx:best.2,dy:best.3,confidence,reliability:0.});
    }}
    out
}

fn one_direction(a:&[[u16;3]],b:&[[u16;3]],w:usize,h:usize,maximum:u16)->Vec<Motion> {
    // Degenerate/small images retain the existing full-search contract.
    if w<8 || h<8 {return match_rgb(a,b,w,h,maximum);}
    let (a1,w1,h1)=downsample(a,w,h);
    let (b1,_,_)=downsample(b,w,h);
    let (a2,w2,h2)=downsample(&a1,w1,h1);
    let (b2,_,_)=downsample(&b1,w1,h1);
    let coarse=match_rgb(&a2,&b2,w2,h2,maximum);
    let middle=expand(&a1,&b1,w1,h1,maximum,&coarse,w2,h2,8);
    expand(a,b,w,h,maximum,&middle,w1,h1,MAX_RADIUS)
}

pub fn prepare_rgb_pyramid(a:&[[u16;3]],b:&[[u16;3]],w:usize,h:usize,maximum:u16)
    ->Result<(Vec<Motion>,Vec<Motion>),&'static str> {
    let n=dimensions(w,h)?;
    if !matches!(maximum,255|1023) || a.len()!=n || b.len()!=n
        || a.iter().chain(b).any(|p|p.iter().any(|&v|v>maximum)) {
        return Err("invalid pyramid RGB contract");
    }
    let mut f=one_direction(a,b,w,h,maximum);
    let mut r=one_direction(b,a,w,h,maximum);
    reciprocal(&mut f,&r,w,h);
    reciprocal(&mut r,&f,w,h);
    Ok((f,r))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn odd_dimensions_and_flat() {
        let (p,w,h)=downsample(&[[1,2,3];15],5,3);
        assert_eq!((w,h),(3,2));assert_eq!(p,vec![[1,2,3];6]);
        let a=vec![[1023,0,42];17*19];
        let (f,r)=prepare_rgb_pyramid(&a,&a,17,19,1023).unwrap();
        assert_eq!(f,r);
        assert!(f.iter().all(|m|m.dx==0&&m.dy==0&&m.reliability==0.));
        assert!(prepare_rgb_pyramid(&a,&a,17,19,255).is_err());
    }
    #[test]
    fn large_block_translation() {
        let (w,h)=(48usize,32usize);
        let a:Vec<[u16;3]>=(0..w*h).map(|i|{
            let k=(i/w/4)*12+i%w/4;
            let v=((k*73+k*k*19)%251) as u16;
            [4*v,1000-4*v,((k*137)%251) as u16*4]
        }).collect();
        let b:Vec<[u16;3]>=(0..w*h).map(|i|a[i/w*w+(i%w).saturating_sub(12)]).collect();
        let (f,r)=prepare_rgb_pyramid(&a,&b,w,h,1023).unwrap();
        let (rr,ff)=prepare_rgb_pyramid(&b,&a,w,h,1023).unwrap();
        assert_eq!(f,ff);assert_eq!(r,rr);
        // Test a block boundary rather than a textureless interior.
        let m=f[15*w+19];
        assert_eq!((m.dx,m.dy),(12,0));
        assert!(m.confidence>0.);
        for field in [&f,&r] {for (i,m) in field.iter().enumerate() {
            let (x,y)=((i%w) as i32,(i/w) as i32);
            assert!(m.dx.abs()<=16&&m.dy.abs()<=16);
            assert!(x+m.dx>=0&&x+m.dx<w as i32&&y+m.dy>=0&&y+m.dy<h as i32);
            assert!((0.0..=1.0).contains(&m.reliability));
        }}
    }
}
