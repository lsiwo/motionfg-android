#![forbid(unsafe_code)]
use std::io::{self, Read, Write};
use motionfg_motion_reference::{dimensions,prepare};

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let mut input=io::stdin().lock();
    let mut header=[0u8;8];
    input.read_exact(&mut header)?;
    let w=u32::from_be_bytes(header[..4].try_into()?) as usize;
    let h=u32::from_be_bytes(header[4..].try_into()?) as usize;
    let n=dimensions(w,h)?;
    let mut a=vec![0;n];
    let mut b=vec![0;n];
    input.read_exact(&mut a)?;
    input.read_exact(&mut b)?;
    let mut extra=[0u8;1];
    if input.read(&mut extra)?!=0 { return Err("trailing frame data".into()); }
    let (f,r)=prepare(&a,&b,w,h)?;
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
