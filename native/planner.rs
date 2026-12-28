//! Pure planning functions plus two JNI entry points. No JVM objects escape a native call.
#![cfg_attr(not(test), no_std)]
use core::{ffi::c_void, ptr, slice};

#[cfg(not(test))]
#[panic_handler]
fn panic(_: &core::panic::PanicInfo) -> ! {
    // No unwinding across JNI.
    #[cfg(target_arch = "aarch64")]
    unsafe { core::arch::asm!("brk #0", options(noreturn)) }
    #[cfg(target_arch = "x86_64")]
    unsafe { core::arch::asm!("ud2", options(noreturn)) }
}

#[derive(Clone, Copy)]
struct Request {
    width: i32,
    height: i32,
    fps: i32,
    duration_ms: i64,
    target_kib: i64,
    source_kbps: i32,
    audio_kbps: i32,
    quality: i32,
    mode: i32,
    can_copy: bool,
    can_hardware: bool,
    codec: i32,
}

fn plan(p: Request) -> [i32; 6] {
    let quality = p.quality.clamp(0, 2) as usize;
    let size_requested = p.target_kib > 0;
    // Never silently use copy to satisfy a requested output size.
    let route = if p.can_copy && !size_requested && matches!(p.mode, 0 | 1 | 4) {
        1
    } else if p.can_hardware && p.mode != 2 {
        2
    } else {
        0
    };
    let dimension = |n: i32, fallback| if n > 0 { n.min(32768) as i64 } else { fallback };
    let area = dimension(p.width, 1920) * dimension(p.height, 1080);
    let fps = if p.fps <= 0 { 30 } else { p.fps.min(480) as i64 };
    // Heuristic millibits per output pixel per frame. Approximate, not a codec guarantee.
    let (density, crf) = match p.codec {
        1 => ([40, 78, 140], [30, 25, 20]),
        2 => ([33, 65, 120], [40, 32, 24]),
        3 => ([65, 125, 225], [29, 23, 18]),
        _ => ([60, 110, 190], [28, 23, 18]),
    };
    let heuristic = (area * fps * density[quality] / 1_000_000).clamp(128, 240_000);
    let audio = p.audio_kbps.clamp(0, 100_000) as i64;
    let duration = p.duration_ms.max(0);
    // 1 kb/s × 1 ms = 1 bit. Reserve 2.5% plus 4 KiB for headers and muxing.
    let budget = (p.target_kib.clamp(0, i32::MAX as i64) - 4).max(0)
        * 8192 * 975 / 1000 / duration.max(1) - audio;
    let impossible = size_requested && (duration == 0 || budget < 64);
    let video = if route == 1 && p.source_kbps > 0 {
        p.source_kbps as i64
    } else if size_requested && duration > 0 {
        budget.clamp(64, 500_000)
    } else if p.source_kbps > 0 {
        heuristic.min((p.source_kbps as i64 * [75, 100, 125][quality] / 100).max(128))
    } else {
        heuristic
    };
    // Round up to KiB. Copy/CRF sizes are only estimates, never hard limits.
    let kib = if duration == 0 { 0 } else {
        let bits = (video + audio).saturating_mul(duration);
        (bits.saturating_mul(1000) / (8192 * 975) + 5).min(i32::MAX as i64)
    };
    let threads = if route == 1 { 1 } else if p.mode == 1 || route == 2 { 2 }
        else if area >= 2560 * 1440 || fps >= 60 { 6 } else { 4 };
    [route, video as i32, threads, crf[quality], kib as i32, impossible as i32]
}

fn order(sizes: &[i64], out: &mut [i32], smallest_first: bool) {
    for (i, x) in out.iter_mut().enumerate() { *x = i as i32; }
    if !smallest_first { return; }
    // Sort index pairs in place, retaining input order for ties, including unknown sizes.
    let key = |i: i32| (sizes[i as usize] < 0, sizes[i as usize].max(0), i);
    let sink = |out: &mut [i32], mut pos: usize| {
        while pos * 2 + 1 < out.len() {
            let mut child = pos * 2 + 1;
            if child + 1 < out.len() && key(out[child]) < key(out[child + 1]) { child += 1; }
            if key(out[child]) <= key(out[pos]) { break; }
            out.swap(pos, child);
            pos = child;
        }
    };
    for i in (0..out.len() / 2).rev() { sink(out, i); }
    for n in (1..out.len()).rev() {
        out.swap(0, n);
        sink(&mut out[..n], 0);
    }
}

// Stable JNI function table offsets as specified in jni.h, including the first
// four reserved slots. This module uses only ordinary primitive JNI arrays.
type Env = *const *const *const c_void;
type Object = *mut c_void;
macro_rules! jni {
    ($env:expr, $slot:expr, $fn:ty) => {
        core::mem::transmute::<*const c_void, $fn>(*(*$env).add($slot))
    }
}

unsafe fn new_ints(env: Env, length: i32) -> Object {
    let new = jni!(env, 179, unsafe extern "system" fn(Env, i32) -> Object);
    new(env, length)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_plasticbuild_prism_Planner_plan(
    env: Env, _: Object, width: i32, height: i32, fps: i32, duration_ms: i64,
    target_kib: i64, source_kbps: i32, audio_kbps: i32, quality: i32, mode: i32,
    can_copy: u8, can_hardware: u8, codec: i32,
) -> Object {
    let result = plan(Request { width, height, fps, duration_ms, target_kib,
        source_kbps, audio_kbps, quality, mode, can_copy: can_copy != 0,
        can_hardware: can_hardware != 0, codec });
    let arr = new_ints(env, result.len() as i32);
    if !arr.is_null() {
        let set = jni!(env, 211, unsafe extern "system" fn(Env, Object, i32, i32, *const i32));
        set(env, arr, 0, result.len() as i32, result.as_ptr());
    }
    arr
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_plasticbuild_prism_Planner_order(
    env: Env, _: Object, sizes: Object, smallest_first: u8,
) -> Object {
    if sizes.is_null() { return new_ints(env, 0); }
    let length = jni!(env, 171, unsafe extern "system" fn(Env, Object) -> i32);
    let n = length(env, sizes);
    let arr = new_ints(env, n);
    if n == 0 || arr.is_null() { return arr; }
    let longs = jni!(env, 188, unsafe extern "system" fn(Env, Object, *mut u8) -> *mut i64);
    let ints = jni!(env, 187, unsafe extern "system" fn(Env, Object, *mut u8) -> *mut i32);
    let release_longs = jni!(env, 196, unsafe extern "system" fn(Env, Object, *mut i64, i32));
    let release_ints = jni!(env, 195, unsafe extern "system" fn(Env, Object, *mut i32, i32));
    let input = longs(env, sizes, ptr::null_mut());
    if input.is_null() { return ptr::null_mut(); }
    let output = ints(env, arr, ptr::null_mut());
    if output.is_null() {
        release_longs(env, sizes, input, 2);
        return ptr::null_mut();
    }
    order(slice::from_raw_parts(input, n as usize),
        slice::from_raw_parts_mut(output, n as usize), smallest_first != 0);
    release_ints(env, arr, output, 0);
    release_longs(env, sizes, input, 2); // JNI_ABORT. Input not modified.
    arr
}

#[cfg(test)]
mod tests {
    use super::*;
    const BASE: Request = Request {
        width: 1920, height: 1080, fps: 30, duration_ms: 60_000, target_kib: 0,
        source_kbps: 8000, audio_kbps: 128, quality: 1, mode: 0,
        can_copy: false, can_hardware: true, codec: 0,
    };
    #[test] fn routes() {
        let copy = Request{can_copy: true, ..BASE};
        assert_eq!(plan(copy)[0], 1);
        assert_eq!(plan(BASE)[0], 2);
        assert_eq!(plan(Request{mode: 2, ..copy})[0], 0);
        assert_eq!(plan(Request{mode: 3, ..copy})[0], 2);
        assert_eq!(plan(Request{mode: 1, can_hardware: false, ..BASE})[2], 2);
    }
    #[test] fn target() {
        let result = plan(Request{can_copy: true, target_kib: 10240, ..BASE});
        assert_eq!(result[0], 2);
        assert!((10230..=10240).contains(&result[4]));
        assert!((1220..=1240).contains(&result[1]));
        assert_eq!(result[5], 0);
        assert_eq!(plan(Request{target_kib: 50, ..BASE})[5], 1);
    }
    #[test] fn batch() {
        let mut permutation = [0;5];
        let sizes = [20, -1, 2, 2, 15];
        order(&sizes, &mut permutation, true);
        assert_eq!(permutation, [2, 3, 4, 0, 1]);
        order(&sizes, &mut permutation, false);
        assert_eq!(permutation, [0, 1, 2, 3, 4]);
    }
    #[test] fn metadata_limits() {
        for n in [i32::MAX, 0, i32::MIN] {
            let r = plan(Request{width: n, height: n, fps: n, duration_ms: i64::MAX,
                target_kib: i64::MAX, source_kbps: n, audio_kbps: n, quality: n, ..BASE});
            assert_eq!(r[4], i32::MAX);
        }
        assert_eq!(plan(Request{duration_ms: 0, ..BASE})[4], 0);
    }
}
