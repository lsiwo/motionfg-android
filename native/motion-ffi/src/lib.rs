//! Narrow C ABI for the unchanged safe trajectory solver.
//! No JNI or Android dependencies in the numerical core.
#![deny(unsafe_op_in_unsafe_fn)]
use motionfg_motion_reference::{dimensions,MAX_PIXELS};
use motionfg_motion_reference::trajectory::prepare_rgb_trajectory;
use std::panic::catch_unwind;

fn solve(input:&[u8],output:&mut [u8])->Result<(),&'static str>{
    if input.len()<10 {return Err("header");}
    let w=u32::from_be_bytes(input[0..4].try_into().unwrap()) as usize;
    let h=u32::from_be_bytes(input[4..8].try_into().unwrap()) as usize;
    let maximum=u16::from_be_bytes(input[8..10].try_into().unwrap());
    let n=dimensions(w,h)?;
    if input.len()!=10+12*n || output.len()!=48*n || !matches!(maximum,255|1023){
        return Err("protocol");
    }
    let decode=|s:&[u8]|->Vec<[u16;3]>{
        s.chunks_exact(6).map(|p|[
            u16::from_be_bytes([p[0],p[1]]),
            u16::from_be_bytes([p[2],p[3]]),
            u16::from_be_bytes([p[4],p[5]])]).collect()
    };
    let a=decode(&input[10..10+6*n]);
    let b=decode(&input[10+6*n..]);
    let (f,r)=prepare_rgb_trajectory(&a,&b,w,h,maximum)?;
    for (m,record) in f.iter().chain(&r).zip(output.chunks_exact_mut(24)){
        record[0..4].copy_from_slice(&m.dx.to_be_bytes());
        record[4..8].copy_from_slice(&m.dy.to_be_bytes());
        record[8..16].copy_from_slice(&m.confidence.to_be_bytes());
        record[16..24].copy_from_slice(&m.reliability.to_be_bytes());
    }
    Ok(())
}

/// # Safety
/// Caller must supply initialized readable input and writable output buffers
/// of the declared lengths, allocated, nonoverlapping and exclusively held
/// for this synchronous call. Raw pointer validity cannot be verified here.
/// Returns 0 on success; negative status means discard the entire output.
/// Unwinding Rust panics are caught; OOM/process aborts are not recoverable.
#[no_mangle]
pub unsafe extern "C" fn motionfg_rgb_trajectory_v1(
    input:*const u8,input_len:usize,output:*mut u8,output_len:usize
)->i32{
    if input.is_null() || output.is_null() || !(22..=10+12*MAX_PIXELS).contains(&input_len)
        || !(48..=48*MAX_PIXELS).contains(&output_len){return -1;}
    match catch_unwind(||{
        // Safety: the C caller owns both disjoint buffers until return.
        let src=unsafe{std::slice::from_raw_parts(input,input_len)};
        let dst=unsafe{std::slice::from_raw_parts_mut(output,output_len)};
        solve(src,dst)
    }){
        Ok(Ok(()))=>0,
        Ok(Err(_))=>-2,
        Err(_)=>-3,
    }
}

#[cfg(test)]
mod tests{
    use super::*;
    #[test]
    fn singleton_and_rejections(){
        let mut req=vec![0u8;22];
        req[0..4].copy_from_slice(&1u32.to_be_bytes());
        req[4..8].copy_from_slice(&1u32.to_be_bytes());
        req[8..10].copy_from_slice(&255u16.to_be_bytes());
        let mut out=[99u8;48];
        assert!(solve(&req,&mut out).is_ok());
        assert_eq!(out,[0u8;48]);
        assert!(solve(&req[..21],&mut out).is_err());
        assert!(solve(&req,&mut out[..47]).is_err());
        req[10]=1;
        assert!(solve(&req,&mut out).is_err());
        assert_eq!(unsafe{motionfg_rgb_trajectory_v1(std::ptr::null(),22,out.as_mut_ptr(),48)},-1);
    }
}
