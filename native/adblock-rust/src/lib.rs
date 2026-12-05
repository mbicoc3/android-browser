use adblock::lists::{FilterSet, ParseOptions};
use adblock::request::Request;
use adblock::Engine;
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

fn build_engine(rules_text: &str) -> Engine {
    let mut filter_set = FilterSet::new(false);
    let rules: Vec<String> = rules_text
        .lines()
        .map(str::trim)
        .filter(|line| !line.is_empty())
        .map(ToString::to_string)
        .collect();
    filter_set.add_filters(&rules, ParseOptions::default());
    Engine::from_filter_set(filter_set, true)
}

fn is_safe_css_selector(selector: &str) -> bool {
    !selector.is_empty()
        && selector.len() <= 180
        && !selector.contains('{')
        && !selector.contains('}')
        && !selector.to_ascii_lowercase().contains("</style")
}

#[no_mangle]
pub extern "system" fn Java_com_example_feature_shield_engine_NativeAdblockBridge_nativeCreateEngine(
    mut env: JNIEnv,
    _class: JClass,
    rules_text: JString,
) -> jlong {
    let input: String = match env.get_string(&rules_text) {
        Ok(s) => s.into(),
        Err(_) => return 0,
    };
    let engine = build_engine(&input);
    Box::into_raw(Box::new(engine)) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_example_feature_shield_engine_NativeAdblockBridge_nativeShouldBlock(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    url: JString,
    source_url: JString,
    request_type: JString,
) -> jboolean {
    if handle == 0 {
        return JNI_FALSE;
    }
    let engine = unsafe { &*(handle as *const Engine) };
    let req_url: String = match env.get_string(&url) {
        Ok(s) => s.into(),
        Err(_) => return JNI_FALSE,
    };
    let src_url: String = env.get_string(&source_url).map(Into::into).unwrap_or_default();
    let req_type: String = env
        .get_string(&request_type)
        .map(Into::into)
        .unwrap_or_else(|_| "other".into());

    match Request::new(&req_url, &src_url, &req_type) {
        Ok(request) => {
            let result = engine.check_network_request(&request);
            if result.matched && result.exception.is_none() {
                JNI_TRUE
            } else {
                JNI_FALSE
            }
        }
        Err(_) => JNI_FALSE,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_feature_shield_engine_NativeAdblockBridge_nativeCosmeticCss(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    url: JString,
) -> jstring {
    if handle == 0 {
        return std::ptr::null_mut();
    }
    let engine = unsafe { &*(handle as *const Engine) };
    let page_url: String = match env.get_string(&url) {
        Ok(s) => s.into(),
        Err(_) => return std::ptr::null_mut(),
    };
    let resources = engine.url_cosmetic_resources(&page_url);
    let selectors: Vec<String> = resources
        .hide_selectors
        .into_iter()
        .filter(|selector| is_safe_css_selector(selector))
        .take(160)
        .collect();
    if selectors.is_empty() {
        return env
            .new_string("")
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut());
    }
    let css = format!(
        "{} {{ display: none !important; visibility: hidden !important; }}",
        selectors.join(", ")
    );
    env.new_string(css)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_example_feature_shield_engine_NativeAdblockBridge_nativeDestroyEngine(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        unsafe {
            drop(Box::from_raw(handle as *mut Engine));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn engine_blocks_tracker_and_respects_exception() {
        let engine = build_engine(
            "||tracker.example.net^\n||allowed.example.net^\n@@||allowed.example.net^\nexample.com##.ad-box",
        );

        let blocked_req = Request::new(
            "https://tracker.example.net/pixel.js",
            "https://example.com/",
            "script",
        )
        .unwrap();
        let blocked_res = engine.check_network_request(&blocked_req);
        assert!(blocked_res.matched && blocked_res.exception.is_none());

        let allowed_req = Request::new(
            "https://allowed.example.net/sdk.js",
            "https://example.com/",
            "script",
        )
        .unwrap();
        let allowed_res = engine.check_network_request(&allowed_req);
        assert!(allowed_res.exception.is_some());

        let cosmetic = engine.url_cosmetic_resources("https://example.com/");
        assert!(cosmetic.hide_selectors.contains(".ad-box"));
        assert!(!is_safe_css_selector(".bad { color: red; }"));
        assert!(!is_safe_css_selector("</style><script>alert(1)</script>"));
    }
}
