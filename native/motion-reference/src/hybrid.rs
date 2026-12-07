//! Conservative whole-pair motion admission. No scene IDs or truth enter
//! the decision; both endpoint fields must independently support a common
//! wide translation. Preserve the original small-search field on rejection.
use super::{Motion,prepare_rgb};
use super::pyramid::prepare_rgb_pyramid;

const LIMIT:i32=16;
const SIDE:usize=33;
const MIN_CONF:f64=0.15;
const MIN_REL:f64=0.05;

fn eligible(m:&Motion)->bool {m.confidence>=MIN_CONF && m.reliability>=MIN_REL}

fn votes(field:&[Motion],w:usize,h:usize,dx:i32,dy:i32,sign:i32)->(usize,usize,u8) {
    let (mut total,mut agree,mut regions)=(0,0,0u8);
    for (i,m) in field.iter().enumerate() {
        if !eligible(m) {continue;}
        total+=1;
        if (sign*m.dx-dx).abs()>1 || (sign*m.dy-dy).abs()>1 {continue;}
        agree+=1;
        let x=i%w;
        let y=i/w;
        let region=usize::from(x>=w/2)+2*usize::from(y>=h/2);
        regions|=1u8<<region;
    }
    (total,agree,regions)
}

fn supported(total:usize,agree:usize,regions:u8,n:usize)->bool {
    // At least 10% of all pixels and a majority of confident evidence
    // in each direction, spread across at least three quadrants.
    agree>=8 && agree*10>=n && agree*2>total && regions.count_ones()>=3
}

// All callers supply validated fields produced by the bounded solver.
pub(super) fn admit(f:&[Motion],r:&[Motion],w:usize,h:usize)->Option<(i32,i32)> {
    if w<8 || h<8 {return None;}
    let mut histogram=[0usize;SIDE*SIDE];
    for (field,sign) in [(f,1),(r,-1)] {
        for m in field {
            if !eligible(m) {continue;}
            let (x,y)=(sign*m.dx,sign*m.dy);
            if x.abs()>LIMIT || y.abs()>LIMIT {continue;}
            histogram[(y+LIMIT) as usize*SIDE+(x+LIMIT) as usize]+=1;
        }
    }
    // Count exact and adjacent integer hypotheses; favor the smaller
    // displacement on a tie. Small shifts participate in the election.
    let mut best=(0usize,i32::MAX,0i32,0i32);
    for y in -LIMIT..=LIMIT {for x in -LIMIT..=LIMIT {
        let mut count=0usize;
        for yy in (y-1).max(-LIMIT)..=(y+1).min(LIMIT) {
            for xx in (x-1).max(-LIMIT)..=(x+1).min(LIMIT) {
                count+=histogram[(yy+LIMIT) as usize*SIDE+(xx+LIMIT) as usize];
            }
        }
        let norm=x*x+y*y;
        if count>best.0 || (count==best.0 && (norm,x,y)<(best.1,best.2,best.3)) {
            best=(count,norm,x,y);
        }
    }}
    let (_,_,dx,dy)=best;
    // Leave a one-pixel guard band beyond the small solver envelope.
    if dx.abs().max(dy.abs())<6 {return None;}
    let (nf,af,qf)=votes(f,w,h,dx,dy,1);
    let (nr,ar,qr)=votes(r,w,h,dx,dy,-1);
    if supported(nf,af,qf,w*h) && supported(nr,ar,qr,w*h) {
        Some((dx,dy))
    } else {None}
}

pub fn prepare_rgb_hybrid(a:&[[u16;3]],b:&[[u16;3]],w:usize,h:usize,maximum:u16)
    ->Result<(Vec<Motion>,Vec<Motion>),&'static str> {
    let small=prepare_rgb(a,b,w,h,maximum)?;
    if a==b || w<8 || h<8 {return Ok(small);}
    let wide=prepare_rgb_pyramid(a,b,w,h,maximum)?;
    // Whole-pair selection preserves the mutual consistency of whichever
    // pair is admitted. No mixing of independently chosen reverse vectors.
    // Require symmetric admission (including tie handling) under swap.
    let admitted=admit(&wide.0,&wide.1,w,h);
    let swapped=admit(&wide.1,&wide.0,w,h);
    if let (Some((x,y)),Some((rx,ry)))=(admitted,swapped) {
        if x==-rx && y==-ry {return Ok(wide);}
    }
    Ok(small)
}

#[cfg(test)]
mod tests {
    use super::*;
    fn m(dx:i32,dy:i32)->Motion {
        Motion{dx,dy,confidence:1.,reliability:1.}
    }
    #[test]
    fn guard_rejects_small_ambiguous_and_localized() {
        let n=16*16;
        let f=vec![m(2,0);n];let r=vec![m(-2,0);n];
        assert_eq!(admit(&f,&r,16,16),None);
        let mut f=vec![m(0,0);n];let mut r=f.clone();
        for y in 0..8 {for x in 0..8 {
            f[y*16+x]=m(12,0);r[y*16+x]=m(-12,0);
        }}
        assert_eq!(admit(&f,&r,16,16),None);
        let f=vec![m(12,0);n];
        assert_eq!(admit(&f,&r,16,16),None);
        let r=vec![m(-12,0);n];
        assert!(admit(&f,&r,16,16).is_some());
        let weak=Motion{dx:12,dy:0,confidence:1.,reliability:0.01};
        assert_eq!(admit(&vec![weak;n],&r,16,16),None);
    }
    #[test]
    fn actual_pair_and_exact_fallback() {
        let (w,h)=(48usize,32usize);
        let a:Vec<[u16;3]>=(0..w*h).map(|i|{
            let k=(i/w/4)*12+i%w/4;
            let v=((k*73+k*k*19)%251) as u16;
            [4*v,1000-4*v,((k*137)%251) as u16*4]
        }).collect();
        let b:Vec<[u16;3]>=(0..w*h).map(|i|a[i/w*w+(i%w).saturating_sub(12)]).collect();
        let hybrid=prepare_rgb_hybrid(&a,&b,w,h,1023).unwrap();
        let wide=prepare_rgb_pyramid(&a,&b,w,h,1023).unwrap();
        assert_eq!(hybrid,wide);
        let swapped=prepare_rgb_hybrid(&b,&a,w,h,1023).unwrap();
        assert_eq!(hybrid.0,swapped.1);assert_eq!(hybrid.1,swapped.0);
        let b:Vec<[u16;3]>=(0..w*h).map(|i|a[i/w*w+(i%w).saturating_sub(1)]).collect();
        assert_eq!(prepare_rgb_hybrid(&a,&b,w,h,1023).unwrap(),
                   prepare_rgb(&a,&b,w,h,1023).unwrap());
        assert_eq!(prepare_rgb_hybrid(&a,&a,w,h,1023).unwrap(),
                   prepare_rgb(&a,&a,w,h,1023).unwrap());
        assert!(prepare_rgb_hybrid(&a,&b,w,h,255).is_err());
    }
}
