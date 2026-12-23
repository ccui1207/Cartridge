#pragma once

#ifdef __cplusplus
extern "C" {
#endif

// Runtime check for ARMv8.2+ dotprod, fp16, and i8mm (matmul_int8).
// Always returns 0 on non-aarch64 or older ARMv8.0-A CPUs so caller falls back safely.
__attribute__((visibility("default"))) int cartridge_has_arm_i8mm(void);

#ifdef __cplusplus
}
#endif
