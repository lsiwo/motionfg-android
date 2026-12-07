//! Local trajectory re-estimation: independent 5x5 matching evidence.
use super::{Motion,prepare_rgb,reciprocal};
use super::pyramid::prepare_rgb_pyramid;
use super::hybrid::admit;
use super::local::patch;

fn motion(dx:i32,dy:i32)->Motion {
    Motion{dx,dy,confidence:0.,reliability:0.}
}

// Rescore hypotheses from all nearby wide vectors, including ambiguous
// 3x3 estimates. The larger footprint must supply its own evidence.
fn proposals(a:&[[u16;3]],b:&[[u16;3]],w:usize,h:usize,maximum:u16,
             small:&[Motion],wide:&[Motion])->Vec<Option<Motion>> {
    let mut out=vec![None;w*h];
    let norm=75*u32::from(maximum);
    for i in 0..w*h {
        let (x,y)=(i%w,i/w);
        let Some(old)=patch(a,b,i,w,h,small[i]) else {continue;};
        let mut offsets=Vec::with_capacity(110);
        for dy in -4..=4 {for dx in -4..=4 {offsets.push((dx,dy));}}
        for yy in y.saturating_sub(2)..=(y+2).min(h-1) {
            for xx in x.saturating_sub(2)..=(x+2).min(w-1) {
                let m=wide[yy*w+xx];
                if m.dx.abs().max(m.dy.abs())>=6 {offsets.push((m.dx,m.dy));}
            }
        }
        offsets.sort_unstable();offsets.dedup();
        let mut ranked=Vec::with_capacity(offsets.len());
        for (dx,dy) in offsets {
            if let Some(cost)=patch(a,b,i,w,h,motion(dx,dy)) {
                ranked.push((cost,dx*dx+dy*dy,dx,dy));
            }
        }
        ranked.sort_unstable();
        let Some(&(best,_,dx,dy))=ranked.first() else {continue;};
        if dx.abs().max(dy.abs())<6 || best*5>old*3 ||
            (old-best)*255<6*norm || best*255>8*norm {continue;}
        // Nearby shifts can belong to the same basin. Compare against
        // every distinct trajectory, including the complete small search.
        let Some(second)=ranked.iter().find(|q|(q.2-dx).abs().max((q.3-dy).abs())>1)
            else {continue;};
        let margin=second.0-best;
        if margin*255<4*norm {continue;}
        let confidence=(f64::from(margin)*255./(12.*f64::from(norm))).min(1.)
            *(1.-f64::from(best)*255./(48.*f64::from(norm)));
        out[i]=Some(Motion{dx,dy,confidence,reliability:0.});
    }
    out
}

fn mutual(f:&[Option<Motion>],r:&[Option<Motion>],w:usize,h:usize)->Vec<Option<usize>> {
    f.iter().enumerate().map(|(i,m)|{
        let m=(*m)?;
        let (x,y)=((i%w) as i32+m.dx,(i/w) as i32+m.dy);
        if x<0 || y<0 || x>=w as i32 || y>=h as i32 {return None;}
        let j=y as usize*w+x as usize;
        let q=r[j]?;
        if q.dx==-m.dx && q.dy==-m.dy {Some(j)} else {None}
    }).collect()
}

fn neighbors(field:&[Option<Motion>],links:&[Option<usize>],i:usize,w:usize,h:usize)->usize {
    let Some(m)=field[i] else {return 0;};
    let (x,y)=(i%w,i/w);
    let mut count=0;
    for yy in y.saturating_sub(2)..=(y+2).min(h-1) {
        for xx in x.saturating_sub(2)..=(x+2).min(w-1) {
            let k=yy*w+xx;
            if links[k].is_none() {continue;}
            if let Some(q)=field[k] {
                if (q.dx-m.dx).abs().max((q.dy-m.dy).abs())<=1 {count+=1;}
            }
        }
    }
    count
}

fn merge(a:&[[u16;3]],b:&[[u16;3]],w:usize,h:usize,maximum:u16,
         mut small:(Vec<Motion>,Vec<Motion>),wide:&(Vec<Motion>,Vec<Motion>))
         ->(Vec<Motion>,Vec<Motion>) {
    let f=proposals(a,b,w,h,maximum,&small.0,&wide.0);
    let r=proposals(b,a,w,h,maximum,&small.1,&wide.1);
    let fl=mutual(&f,&r,w,h);
    let rl=mutual(&r,&f,w,h);
    let mut changed=false;
    for (i,j) in fl.iter().enumerate() {
        let Some(j)=*j else {continue;};
        // Support is from independent reciprocal 5x5 proposals only.
        if neighbors(&f,&fl,i,w,h)<3 || neighbors(&r,&rl,j,w,h)<3 {continue;}
        small.0[i]=f[i].unwrap();
        small.1[j]=r[j].unwrap();
        changed=true;
    }
    if changed {
        reciprocal(&mut small.0,&small.1,w,h);
        reciprocal(&mut small.1,&small.0,w,h);
    }
    small
}

pub fn prepare_rgb_trajectory(a:&[[u16;3]],b:&[[u16;3]],w:usize,h:usize,maximum:u16)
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
    #[test]
    fn weak_seed_can_be_revalidated() {
        let (w,h)=(32usize,16usize);
        let a:Vec<[u16;3]>=(0..w*h).map(|i|{
            let v=((i*73+i*i*19)%251) as u16;
            [v,250-v,(v*3)%251]
        }).collect();
        let b:Vec<[u16;3]>=(0..w*h).map(|i|a[i/w*w+(i%w).saturating_sub(8)]).collect();
        let n=w*h;
        let small=(vec![motion(0,0);n],vec![motion(0,0);n]);
        let mut wide=small.clone();
        for y in 4..12 {for x in 4..12 {
            wide.0[y*w+x]=motion(8,0);
            wide.1[y*w+x+8]=motion(-8,0);
        }}
        let new=merge(&a,&b,w,h,255,small.clone(),&wide);
        assert_eq!(new.0[8*w+8].dx,8);
        assert_eq!(new.1[8*w+16].dx,-8);
        assert!(new.0[8*w+8].reliability>0.);
        let swapped=merge(&b,&a,w,h,255,small.clone(),&(wide.1.clone(),wide.0.clone()));
        assert_eq!(new.0,swapped.1);assert_eq!(new.1,swapped.0);
        assert_eq!(merge(&a,&a,w,h,255,small.clone(),&wide),small);
    }
}
