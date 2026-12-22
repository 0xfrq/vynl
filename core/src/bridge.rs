#[cfg(target_os = "android")]
mod android {
    use jni::{
        JNIEnv,
        objects::{JClass, JString},
        sys::jstring,
    };

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_app_vynl_Core_run(
        mut env: JNIEnv,
        _class: JClass,
        action: JString,
        argument: JString,
        body: JString,
    ) -> jstring {
        let mut call = || -> jni::errors::Result<jstring> {
            let action: String = env.get_string(&action)?.into();
            let argument: String = env.get_string(&argument)?.into();
            let body: String = env.get_string(&body)?.into();
            let result = crate::run(&action, &argument, &body);
            Ok(env.new_string(result)?.into_raw())
        };
        call().unwrap_or(std::ptr::null_mut())
    }
}

#[cfg(any(target_os = "ios", test))]
mod apple {
    use std::ffi::{CStr, CString, c_char};

    #[unsafe(no_mangle)]
    pub unsafe extern "C" fn vynl_run(
        action: *const c_char,
        arg: *const c_char,
        body: *const c_char,
    ) -> *mut c_char {
        if action.is_null() || arg.is_null() || body.is_null() {
            return std::ptr::null_mut();
        }
        // Callers lend three NUL-terminated strings for the duration of this call.
        let result = unsafe {
            crate::run(
                &CStr::from_ptr(action).to_string_lossy(),
                &CStr::from_ptr(arg).to_string_lossy(),
                &CStr::from_ptr(body).to_string_lossy(),
            )
        };
        CString::new(result).unwrap_or_default().into_raw()
    }

    #[unsafe(no_mangle)]
    pub unsafe extern "C" fn vynl_free(result: *mut c_char) {
        if !result.is_null() {
            // The platform returns the same allocation exactly once.
            drop(unsafe { CString::from_raw(result) });
        }
    }

    #[test]
    fn caller_can_release_owned_result() {
        unsafe {
            let output = vynl_run(c"catalog".as_ptr(), c"".as_ptr(), c"{}".as_ptr());
            assert_eq!(CStr::from_ptr(output), c"[]");
            vynl_free(output);
        }
    }
}
