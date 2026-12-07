//! Paired local wide-motion admission after the conservative global gate.
use super::{Motion,prepare_rgb,reciprocal};
use super::pyramid::prepare_rgb_pyramid;
use super::hybrid::admit;

fn target(i:usize,m:Motion,w:usize,h:usize)->Option<usize> {
    let (x,y)=((i%w) as i32+m.dx,(i/w) as i32+m.dy);
    if x>=0 && y>=0 && x<w as i32 && y<h as i32 {
        Some(y as usize*w+x as usize)
    } else {None}
}

fn support(field:&[Motion],i:usize,w:usize,h:usize,m:Motion)->bool {
    let (x,y)=(i%w,i/w);
    let mut count=0;
    for yy in y.saturating_sub(2)..=(y+2).min(h-1) {
        for xx in x.saturating_sub(2)..=(x+2).min(w-1) {
            let q=field[yy*w+xx];
            if q.confidence>=0.15 && q.reliability>=0.05 &&
                (q.dx-m.dx).abs()<=1 && (q.dy-m.dy).abs()<=1 {count+=1;}
        }
    }
    count>=5
}

// Compare exactly the same full 5x5 source support. At frame boundaries
// where either candidate is invalid, reject the wide substitution.
pub(super) fn patch(a:&[[u16;3]],b:&[[u16;3]],i:usize,w:usize,h:usize,m:Motion)->Option<u32> {
    let (x,y)=((i%w) as i32,(i/w) as i32);
    let (u,v)=(x+m.dx,y+m.dy);
    if x<2 || y<2 || u<2 || v<2 || x+2>=w as i32 || y+2>=h as i32 ||
        u+2>=w as i32 || v+2>=h as i32 {return None;}
    let mut sum=0u32;
    for dy in -2..=2 {for dx in -2..=2 {
        let p=a[(y+dy) as usize*w+(x+dx) as usize];
        let q=b[(v+dy) as usize*w+(u+dx) as usize];
        for c in 0..3 {sum+=u32::from(p[c].abs_diff(q[c]));}
    }}
    Some(sum)
}

fn improves(a:&[[u16;3]],b:&[[u16;3]],i:usize,w:usize,h:usize,maximum:u16,
            small:Motion,wide:Motion)->bool {
    if let (Some(s),Some(t))=(patch(a,b,i,w,h,small),patch(a,b,i,w,h,wide)) {
        // Exact integer gates: >=40% relative improvement, at least
        // 6/255 normalized mean-code improvement, residual <=8/255.
        t*5<=s*3 && (s-t)*255>=6*75*u32::from(maximum) &&
            t*255<=8*75*u32::from(maximum)
    } else {false}
}

fn merge(a:&[[u16;3]],b:&[[u16;3]],w:usize,h:usize,maximum:u16,
         mut small:(Vec<Motion>,Vec<Motion>),wide:&(Vec<Motion>,Vec<Motion>))
         ->(Vec<Motion>,Vec<Motion>) {
    // All decisions read original fields; mutual exact links form a
    // one-to-one partial mapping, so accepted writes cannot collide.
    let mut pairs=Vec::new();
    for (i,&m) in wide.0.iter().enumerate() {
        if m.dx.abs().max(m.dy.abs())<6 || m.confidence<0.15 || m.reliability<0.05 {continue;}
        let Some(j)=target(i,m,w,h) else {continue;};
        let r=wide.1[j];
        if r.dx!=-m.dx || r.dy!=-m.dy || r.confidence<0.15 || r.reliability<0.05 {continue;}
        if !support(&wide.0,i,w,h,m) || !support(&wide.1,j,w,h,r) {continue;}
        if improves(a,b,i,w,h,maximum,small.0[i],m) &&
            improves(b,a,j,w,h,maximum,small.1[j],r) {pairs.push((i,j));}
    }
    if pairs.is_empty() {return small;}
    for (i,j) in pairs {
        small.0[i]=wide.0[i];
        small.1[j]=wide.1[j];
    }
    // Old reliability cannot be reused after a partial field substitution.
    reciprocal(&mut small.0,&small.1,w,h);
    reciprocal(&mut small.1,&small.0,w,h);
    small
}

pub fn prepare_rgb_local(a:&[[u16;3]],b:&[[u16;3]],w:usize,h:usize,maximum:u16)
    ->Result<(Vec<Motion>,Vec<Motion>),&'static str> {
    let small=prepare_rgb(a,b,w,h,maximum)?;
    if a==b || w<8 || h<8 {return Ok(small);}
    let wide=prepare_rgb_pyramid(a,b,w,h,maximum)?;
    if let (Some((x,y)),Some((rx,ry)))=(admit(&wide.0,&wide.1,w,h),admit(&wide.1,&wide.0,w,h)) {
        if x==-rx && y==-ry {return Ok(wide);}
    }
    Ok(merge(a,b,w,h,maximum,small,&wide))
}

#[cfg(test)]
mod tests {
    use super::*;
    fn m(dx:i32)->Motion {Motion{dx,dy:0,confidence:1.,reliability:1.}}
    #[test]
    fn exact_pair_and_symmetric_merge() {
        let (w,h)=(32usize,16usize);
        let a:Vec<[u16;3]>=(0..w*h).map(|i|{
            let v=((i*73+i*i*19)%251) as u16;
            [v,250-v,(v*3)%251]
        }).collect();
        let b:Vec<[u16;3]>=(0..w*h).map(|i|a[i/w*w+(i%w).saturating_sub(8)]).collect();
        let n=w*h;
        let small=(vec![m(0);n],vec![m(0);n]);
        let mut wide=small.clone();
        for y in 4..12 {for x in 4..12 {
            wide.0[y*w+x]=m(8);wide.1[y*w+x+8]=m(-8);
        }}
        let new=merge(&a,&b,w,h,255,small.clone(),&wide);
        assert_eq!(new.0[8*w+8].dx,8);
        assert_eq!(new.1[8*w+16].dx,-8);
        assert_eq!(new.0[0].dx,0);
        let swapped=merge(&b,&a,w,h,255,small.clone(),&(wide.1.clone(),wide.0.clone()));
        assert_eq!(new.0,swapped.1);assert_eq!(new.1,swapped.0);
        // Reject all candidates when reverse links do not exist.
        assert_eq!(merge(&a,&b,w,h,255,small.clone(),&(wide.0,small.1.clone())),small);
    }
    #[test]
    fn exact_small_fallback() {
        let a=vec![[255,0,20];16*16];
        assert_eq!(prepare_rgb_local(&a,&a,16,16,255).unwrap(),
                   prepare_rgb(&a,&a,16,16,255).unwrap());
        assert!(prepare_rgb_local(&a,&a,16,16,254).is_err());
    }
}
