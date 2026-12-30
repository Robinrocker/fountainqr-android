use crate::fountain::*;
use jni::{
    objects::{JByteArray, JObject, JString},
    sys::{jbyteArray, jfloat, jint, jintArray, jstring},
    JNIEnv,
};
use serde_json::json;
use std::{
    panic::{catch_unwind, AssertUnwindSafe},
    sync::{LazyLock, Mutex, MutexGuard},
    time::{SystemTime, UNIX_EPOCH},
};

static TX: Mutex<Option<Encoder>> = Mutex::new(None);
static RX: LazyLock<Mutex<Decoder>> = LazyLock::new(|| Mutex::new(Decoder::default()));
fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|e| e.into_inner())
}
fn guard<T: Default>(f: impl FnOnce() -> T) -> T {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or_default()
}
fn bytes(env: &JNIEnv, data: JByteArray) -> Vec<u8> {
    if matches!(env.get_array_length(&data), Ok(1..=262144)) {
        env.convert_byte_array(data).unwrap_or_default()
    } else {
        vec![]
    }
}
fn string(env: &JNIEnv, s: String) -> jstring {
    env.new_string(s).map(|s| s.into_raw()).unwrap_or_default()
}

#[no_mangle]
pub extern "system" fn Java_local_fountainqr_nativebridge_FountainQrNative_startEncodeSession(
    env: JNIEnv,
    _this: JObject,
    data: JByteArray,
    size: jint,
) -> jstring {
    guard(|| {
        let data = bytes(&env, data);
        let mut tx = lock(&TX);
        static NEXT: LazyLock<std::sync::atomic::AtomicU16> = LazyLock::new(|| {
            std::sync::atomic::AtomicU16::new(
                SystemTime::now()
                    .duration_since(UNIX_EPOCH)
                    .unwrap_or_default()
                    .subsec_nanos() as u16,
            )
        });
        let id = NEXT.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        let info = match Encoder::new(data, size, id) {
            Ok(enc) => {
                let info = enc.info();
                *tx = Some(enc);
                info
            }
            Err(error) => {
                *tx = None;
                json!({"ok":false,"error":error})
            }
        };
        drop(tx);
        string(&env, info.to_string())
    })
}
#[no_mangle]
pub extern "system" fn Java_local_fountainqr_nativebridge_FountainQrNative_nextDroplet(
    env: JNIEnv,
    _this: JObject,
    seq: jint,
) -> jstring {
    guard(|| {
        string(
            &env,
            u32::try_from(seq)
                .ok()
                .and_then(|seed| lock(&TX).as_ref().map(|e| e.droplet(seed)))
                .unwrap_or_default(),
        )
    })
}
#[no_mangle]
pub extern "system" fn Java_local_fountainqr_nativebridge_FountainQrNative_renderQrMatrix(
    mut env: JNIEnv,
    _this: JObject,
    content: JString,
) -> jintArray {
    guard(|| {
        let text: String = env.get_string(&content).map(Into::into).unwrap_or_default();
        let matrix = render_qr_matrix(&text);
        let Ok(array) = env.new_int_array(matrix.len() as i32) else {
            return std::ptr::null_mut();
        };
        if !matrix.is_empty() && env.set_int_array_region(&array, 0, &matrix).is_err() {
            return std::ptr::null_mut();
        }
        array.into_raw()
    })
}
#[no_mangle]
pub extern "system" fn Java_local_fountainqr_nativebridge_FountainQrNative_feedDroplet(
    mut env: JNIEnv,
    _this: JObject,
    content: JString,
) -> jstring {
    guard(|| {
        let text: String = env.get_string(&content).map(Into::into).unwrap_or_default();
        let status = lock(&RX).feed(&text);
        string(&env, status.to_string())
    })
}
#[no_mangle]
pub extern "system" fn Java_local_fountainqr_nativebridge_FountainQrNative_takeDecodedBytes(
    env: JNIEnv,
    _this: JObject,
) -> jbyteArray {
    guard(|| {
        env.byte_array_from_slice(lock(&RX).bytes())
            .map(|a| a.into_raw())
            .unwrap_or_default()
    })
}
#[no_mangle]
pub extern "system" fn Java_local_fountainqr_nativebridge_FountainQrNative_resetDecoder(
    _env: JNIEnv,
    _this: JObject,
) {
    guard(|| *lock(&RX) = Decoder::default())
}
#[no_mangle]
pub extern "system" fn Java_local_fountainqr_nativebridge_FountainQrNative_simulateDropTest(
    env: JNIEnv,
    _this: JObject,
    data: JByteArray,
    size: jint,
    rate: jfloat,
) -> jstring {
    guard(|| {
        let result = match simulate_drop_test(&bytes(&env, data), size, rate) {
            Ok(stats) => json!(stats),
            Err(error) => json!({"ok":false,"error":error,"crcMatched":false}),
        };
        string(&env, result.to_string())
    })
}
