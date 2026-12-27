#![cfg(target_os = "android")]
//! JNI surface for the Morneye add-on engine (`com.lokal.music.nativeapp.morneye.MorneyeBridge`).
//!
//! The guest's synchronous `host(method, json)` call is forwarded to Kotlin
//! (`MorneyeEvents.onHostCall`), which answers later through `nativeHostReply`. Invocations
//! and progress callbacks run on a short-lived thread and report back through
//! `MorneyeEvents.onResult`, so no JNI call ever blocks the UI thread.

use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

use futures::channel::oneshot;
use futures::future::BoxFuture;
use jni::objects::{GlobalRef, JByteArray, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jbyteArray, jlong, jstring};
use jni::{JNIEnv, JavaVM};

use crate::morneye::{Engine, Host};
use crate::morneye_crypto;

static NEXT_ID: AtomicI64 = AtomicI64::new(1);
static NEXT_CALL: AtomicU64 = AtomicU64::new(1);

struct Entry {
    engine: Engine,
    events: GlobalRef,
    vm: Arc<JavaVM>,
}

fn engines() -> &'static Mutex<HashMap<i64, Arc<Entry>>> {
    static ENGINES: OnceLock<Mutex<HashMap<i64, Arc<Entry>>>> = OnceLock::new();
    ENGINES.get_or_init(Default::default)
}

fn pending() -> &'static Mutex<HashMap<u64, oneshot::Sender<String>>> {
    static PENDING: OnceLock<Mutex<HashMap<u64, oneshot::Sender<String>>>> = OnceLock::new();
    PENDING.get_or_init(Default::default)
}

fn host_error(message: &str) -> String {
    serde_json::json!({ "success": false, "error": message }).to_string()
}

fn json_error(message: &str) -> String {
    serde_json::json!({ "ok": false, "error": message }).to_string()
}

fn read_string(env: &mut JNIEnv, value: &JString) -> Result<String, String> {
    env.get_string(value).map(String::from).map_err(|e| e.to_string())
}

fn out_string(env: &JNIEnv, value: String) -> jstring {
    env.new_string(value).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

fn entry(handle: i64) -> Option<Arc<Entry>> {
    engines().lock().ok()?.get(&handle).cloned()
}

fn host_call(vm: &JavaVM, events: &GlobalRef, id: i64, method: String, json: String) -> BoxFuture<'static, String> {
    let (tx, rx) = oneshot::channel::<String>();
    let call = NEXT_CALL.fetch_add(1, Ordering::SeqCst);
    if let Ok(mut map) = pending().lock() {
        map.insert(call, tx);
    }
    let sent = (|| -> Result<(), String> {
        let mut env = vm.attach_current_thread().map_err(|e| e.to_string())?;
        let m = env.new_string(&method).map_err(|e| e.to_string())?;
        let j = env.new_string(&json).map_err(|e| e.to_string())?;
        let result = env.call_method(
            events.as_obj(),
            "onHostCall",
            "(JJLjava/lang/String;Ljava/lang/String;)V",
            &[JValue::Long(id), JValue::Long(call as i64), JValue::from(&m), JValue::from(&j)],
        );
        if result.is_err() {
            let _ = env.exception_clear();
        }
        result.map(|_| ()).map_err(|e| e.to_string())
    })();
    if let Err(error) = sent {
        if let Ok(mut map) = pending().lock() {
            map.remove(&call);
        }
        let body = host_error(&error);
        return Box::pin(async move { body });
    }
    Box::pin(async move { rx.await.unwrap_or_else(|_| host_error("Host call dropped")) })
}

fn report(entry: &Entry, request: i64, ok: bool, payload: String) {
    let Ok(mut env) = entry.vm.attach_current_thread() else { return };
    let Ok(text) = env.new_string(&payload) else { return };
    let result = env.call_method(
        entry.events.as_obj(),
        "onResult",
        "(JZLjava/lang/String;)V",
        &[JValue::Long(request), JValue::Bool(ok as u8), JValue::from(&text)],
    );
    if result.is_err() {
        let _ = env.exception_clear();
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_lokal_music_nativeapp_morneye_MorneyeBridge_nativeStart<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    code: JString<'local>,
    bootstrap: JString<'local>,
    config: JString<'local>,
    events: JObject<'local>,
) -> jstring {
    let result = (|| -> Result<i64, String> {
        let code = read_string(&mut env, &code)?;
        let bootstrap = read_string(&mut env, &bootstrap)?;
        let config = read_string(&mut env, &config)?;
        let vm = Arc::new(env.get_java_vm().map_err(|e| e.to_string())?);
        let events = env.new_global_ref(&events).map_err(|e| e.to_string())?;
        let id = NEXT_ID.fetch_add(1, Ordering::SeqCst);
        let host_vm = vm.clone();
        let host_events = events.clone();
        let host: Host = Arc::new(move |method, json| host_call(&host_vm, &host_events, id, method, json));
        let engine = Engine::start(code, bootstrap, config, host)?;
        let entry = Arc::new(Entry { engine, events, vm });
        engines().lock().map_err(|_| "engine registry poisoned".to_string())?.insert(id, entry);
        Ok(id)
    })();
    let body = match result {
        Ok(handle) => serde_json::json!({ "ok": true, "handle": handle }).to_string(),
        Err(error) => json_error(&error),
    };
    out_string(&env, body)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_lokal_music_nativeapp_morneye_MorneyeBridge_nativeMethods<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
) -> jstring {
    let methods = entry(handle).map(|e| e.engine.methods()).unwrap_or_default();
    out_string(&env, serde_json::to_string(&methods).unwrap_or_else(|_| "[]".into()))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_lokal_music_nativeapp_morneye_MorneyeBridge_nativeIsClosed<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
) -> jboolean {
    entry(handle).map(|e| e.engine.is_closed()).unwrap_or(true) as jboolean
}

/// Starts `method(args)` on the add-on; the JSON result arrives in `MorneyeEvents.onResult`.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_lokal_music_nativeapp_morneye_MorneyeBridge_nativeInvoke<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    request: jlong,
    method: JString<'local>,
    args: JString<'local>,
    timeout_ms: jlong,
) {
    let (Ok(method), Ok(args)) = (read_string(&mut env, &method), read_string(&mut env, &args)) else { return };
    let Some(entry) = entry(handle) else { return };
    std::thread::spawn(move || {
        // Keep the JVM thread attached until `entry` (which owns `GlobalRef`) is dropped.
        let vm = entry.vm.clone();
        let _attach = vm.attach_current_thread();
        let result = futures::executor::block_on(entry.engine.invoke(method, args, timeout_ms.max(0) as u64));
        match result {
            Ok(json) => report(&entry, request, true, json),
            Err(error) => report(&entry, request, false, error),
        }
        drop(entry);
    });
}

/// Runs the add-on's progress callback `id` inside its current host call.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_lokal_music_nativeapp_morneye_MorneyeBridge_nativeCallback<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    request: jlong,
    callback_id: jlong,
    args: JString<'local>,
) {
    let Ok(args) = read_string(&mut env, &args) else { return };
    let Some(entry) = entry(handle) else { return };
    std::thread::spawn(move || {
        // Keep the JVM thread attached until `entry` (which owns `GlobalRef`) is dropped.
        let vm = entry.vm.clone();
        let _attach = vm.attach_current_thread();
        let error = futures::executor::block_on(entry.engine.callback(callback_id.max(0) as u64, args));
        report(&entry, request, true, error);
        drop(entry);
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_lokal_music_nativeapp_morneye_MorneyeBridge_nativeHostReply<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    call: jlong,
    reply: JString<'local>,
) {
    let Ok(reply) = read_string(&mut env, &reply) else { return };
    let sender = pending().lock().ok().and_then(|mut map| map.remove(&(call as u64)));
    if let Some(sender) = sender {
        let _ = sender.send(reply);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_lokal_music_nativeapp_morneye_MorneyeBridge_nativeClose<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
) {
    let removed = engines().lock().ok().and_then(|mut map| map.remove(&handle));
    if let Some(entry) = removed {
        entry.engine.close();
    }
}

fn throw(env: &mut JNIEnv, message: &str) -> jbyteArray {
    let _ = env.throw_new("java/lang/IllegalArgumentException", message);
    std::ptr::null_mut()
}

fn bytes(env: &JNIEnv, value: &JByteArray) -> Result<Vec<u8>, String> {
    env.convert_byte_array(value).map_err(|e| e.to_string())
}

fn byte_array(env: &mut JNIEnv, data: Result<Vec<u8>, String>) -> jbyteArray {
    match data {
        Ok(data) => match env.byte_array_from_slice(&data) {
            Ok(array) => array.into_raw(),
            Err(error) => throw(env, &error.to_string()),
        },
        Err(error) => throw(env, &error),
    }
}

/// AES or Blowfish in CBC/CTR mode, as the desktop add-on host offers.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_lokal_music_nativeapp_morneye_MorneyeBridge_nativeCipher<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    data: JByteArray<'local>,
    algorithm: JString<'local>,
    mode: JString<'local>,
    key: JByteArray<'local>,
    iv: JByteArray<'local>,
    pkcs7: jboolean,
    decrypt: jboolean,
) -> jbyteArray {
    let outcome = (|| -> Result<Vec<u8>, String> {
        let data = bytes(&env, &data)?;
        let algorithm = read_string(&mut env, &algorithm)?;
        let mode = read_string(&mut env, &mode)?;
        let key = bytes(&env, &key)?;
        let iv = bytes(&env, &iv)?;
        morneye_crypto::transform(&data, &algorithm, &mode, &key, &iv, pkcs7 != 0, decrypt != 0)
    })();
    byte_array(&mut env, outcome)
}

/// AES-256-GCM sealing for add-on logins and settings.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_lokal_music_nativeapp_morneye_MorneyeBridge_nativeSeal<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    data: JByteArray<'local>,
    key: JByteArray<'local>,
    nonce: JByteArray<'local>,
) -> jbyteArray {
    let outcome = (|| -> Result<Vec<u8>, String> {
        morneye_crypto::seal(&bytes(&env, &data)?, &bytes(&env, &key)?, &bytes(&env, &nonce)?)
    })();
    byte_array(&mut env, outcome)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_lokal_music_nativeapp_morneye_MorneyeBridge_nativeOpen<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    data: JByteArray<'local>,
    key: JByteArray<'local>,
) -> jbyteArray {
    let outcome = (|| -> Result<Vec<u8>, String> { morneye_crypto::open(&bytes(&env, &data)?, &bytes(&env, &key)?) })();
    byte_array(&mut env, outcome)
}
