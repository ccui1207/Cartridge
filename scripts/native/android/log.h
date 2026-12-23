#pragma once

// Host-only shim for compiling the Android engine in probe_switch.cpp.
#include <cstdlib>

constexpr int ANDROID_LOG_INFO = 4;
int __android_log_print(int, const char*, const char* format, ...);

#ifdef _WIN32
inline int setenv(const char* name, const char* value, int) { return _putenv_s(name, value); }
inline int unsetenv(const char* name) { return _putenv_s(name, ""); }
#endif
