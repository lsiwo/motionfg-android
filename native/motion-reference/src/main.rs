#![forbid(unsafe_code)]
use std::io::{self, Read, Write};
use motionfg_motion_reference::{dimensions,prepare,prepare_rgb};
use motionfg_motion_reference::fractional::prepare_rgb_fractional;
use motionfg_motion_reference::pyramid::prepare_rgb_pyramid;
use motionfg_motion_reference::hybrid::prepare_rgb_hybrid;
use motionfg_motion_reference::local::prepare_rgb_local;
use motionfg_motion_reference::trajectory::prepare_rgb_trajectory;

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let args:Vec<String>=std::env::args().skip(1).collect();
    let mode=match args.as_slice() {
        []=>0,
        [mode] if mode=="--rgb"=>1,
        [mode] if mode=="--rgb-fractional"=>2,
        [mode] if mode=="--rgb-pyramid"=>3,
        [mode] if mode=="--rgb-hybrid"=>4,
        [mode] if mode=="--rgb-local"=>5,
        [mode] if mode=="--rgb-trajectory"=>6,
        _=>return Err("unknown motion protocol".into()),
    };
    let mut input=io::stdin().lock();
    let mut header=[0u8;8];
    input.read_exact(&mut header)?;
    let w=u32::from_be_bytes(header[..4].try_into()?) as usize;
    let h=u32::from_be_bytes(header[4..].try_into()?) as usize;
    let n=dimensions(w,h)?;
    let (f,r)=if mode!=0 {
        let mut code=[0u8;2];
        input.read_exact(&mut code)?;
        let maximum=u16::from_be_bytes(code);
        if !matches!(maximum,255|1023) {return Err("invalid RGB maximum".into());}
        let mut read_frame=||->io::Result<Vec<[u16;3]>> {
            let mut pixels=vec![[0u16;3];n];
            for p in &mut pixels {
                for c in p {
                    input.read_exact(&mut code)?;
                    *c=u16::from_be_bytes(code);
                }
            }
            Ok(pixels)
        };
        let a=read_frame()?;
        let b=read_frame()?;
        let mut extra=[0u8;1];
        if input.read(&mut extra)?!=0 {return Err("trailing frame data".into());}
        if mode==2 {
            let (f,r)=prepare_rgb_fractional(&a,&b,w,h,maximum)?;
            let mut output=io::BufWriter::new(io::stdout().lock());
            for field in [f,r] {
                for m in field {
                    // Same record size, explicit mode changes vector units.
                    output.write_all(&m.dx8.to_be_bytes())?;
                    output.write_all(&m.dy8.to_be_bytes())?;
                    output.write_all(&m.confidence.to_be_bytes())?;
                    output.write_all(&m.reliability.to_be_bytes())?;
                }
            }
            output.flush()?;
            return Ok(());
        }
        if mode==6 {prepare_rgb_trajectory(&a,&b,w,h,maximum)?}
        else if mode==5 {prepare_rgb_local(&a,&b,w,h,maximum)?}
        else if mode==4 {prepare_rgb_hybrid(&a,&b,w,h,maximum)?}
        else if mode==3 {prepare_rgb_pyramid(&a,&b,w,h,maximum)?}
        else {prepare_rgb(&a,&b,w,h,maximum)?}
    } else {
        let mut a=vec![0;n];
        let mut b=vec![0;n];
        input.read_exact(&mut a)?;
        input.read_exact(&mut b)?;
        let mut extra=[0u8;1];
        if input.read(&mut extra)?!=0 { return Err("trailing frame data".into()); }
        prepare(&a,&b,w,h)?
    };
    let mut output=io::BufWriter::new(io::stdout().lock());
    for field in [f,r] {
        for m in field {
            output.write_all(&m.dx.to_be_bytes())?;
            output.write_all(&m.dy.to_be_bytes())?;
            output.write_all(&m.confidence.to_be_bytes())?;
            output.write_all(&m.reliability.to_be_bytes())?;
        }
    }
    output.flush()?;
    Ok(())
}
