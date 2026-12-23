# Pure-CMake reproducible patcher for pinned third_party/llama.cpp CPU repack sources.
# Writes generated sources into ${CARTRIDGE_GEN_DIR}; leaves third_party/llama.cpp untouched.

if(NOT DEFINED CARTRIDGE_LLAMA_SRC OR NOT DEFINED CARTRIDGE_GEN_DIR)
    message(FATAL_ERROR "PatchGgmlCpu.cmake requires CARTRIDGE_LLAMA_SRC and CARTRIDGE_GEN_DIR")
endif()

file(MAKE_DIRECTORY "${CARTRIDGE_GEN_DIR}")

function(cartridge_replace_once VAR_NAME NEEDLE REPLACEMENT LABEL)
    string(FIND "${${VAR_NAME}}" "${NEEDLE}" _pos)
    if(_pos EQUAL -1)
        message(FATAL_ERROR "PatchGgmlCpu.cmake: anchor not found for '${LABEL}'")
    endif()
    string(LENGTH "${NEEDLE}" _nlen)
    string(LENGTH "${${VAR_NAME}}" _tlen)
    math(EXPR _after "${_pos} + ${_nlen}")
    string(SUBSTRING "${${VAR_NAME}}" 0 ${_pos} _prefix)
    math(EXPR _rest_len "${_tlen} - ${_after}")
    string(SUBSTRING "${${VAR_NAME}}" ${_after} ${_rest_len} _suffix)
    string(FIND "${_suffix}" "${NEEDLE}" _dup)
    if(NOT _dup EQUAL -1)
        message(FATAL_ERROR "PatchGgmlCpu.cmake: duplicate anchor found for '${LABEL}'")
    endif()
    set(${VAR_NAME} "${_prefix}${REPLACEMENT}${_suffix}" PARENT_SCOPE)
endfunction()

function(cartridge_replace_range VAR_NAME START_NEEDLE END_NEEDLE INCLUDE_END_NEEDLE REPLACEMENT LABEL)
    string(FIND "${${VAR_NAME}}" "${START_NEEDLE}" _start)
    if(_start EQUAL -1)
        message(FATAL_ERROR "PatchGgmlCpu.cmake: start anchor not found for '${LABEL}'")
    endif()
    string(LENGTH "${${VAR_NAME}}" _tlen)
    math(EXPR _tail_len "${_tlen} - ${_start}")
    string(SUBSTRING "${${VAR_NAME}}" ${_start} ${_tail_len} _tail)
    string(FIND "${_tail}" "${END_NEEDLE}" _rel_end)
    if(_rel_end EQUAL -1)
        message(FATAL_ERROR "PatchGgmlCpu.cmake: end anchor not found for '${LABEL}'")
    endif()
    math(EXPR _end "${_start} + ${_rel_end}")
    if(INCLUDE_END_NEEDLE)
        string(LENGTH "${END_NEEDLE}" _elen)
        math(EXPR _end "${_end} + ${_elen}")
    endif()
    string(SUBSTRING "${${VAR_NAME}}" 0 ${_start} _prefix)
    math(EXPR _rest_len "${_tlen} - ${_end}")
    string(SUBSTRING "${${VAR_NAME}}" ${_end} ${_rest_len} _suffix)
    set(${VAR_NAME} "${_prefix}${REPLACEMENT}${_suffix}" PARENT_SCOPE)
endfunction()

# 1. Patch ggml-cpu/ggml-cpu.c for runtime dotprod / i8mm detection.
file(READ "${CARTRIDGE_LLAMA_SRC}/ggml/src/ggml-cpu/ggml-cpu.c" _cpu_c)
string(REPLACE "\r\n" "\n" _cpu_c "${_cpu_c}")

cartridge_replace_once(_cpu_c
    "#include \"tiled/tiled.h\""
    "#include \"tiled/tiled.h\"\n#include \"ArmCpuFeatures.h\""
    "ggml-cpu.c include ArmCpuFeatures.h")

cartridge_replace_range(_cpu_c
    "int ggml_cpu_has_dotprod(void) {"
    "int ggml_cpu_has_sve(void) {"
    FALSE
    "int ggml_cpu_has_dotprod(void) {\n#if defined(__aarch64__)\n    return cartridge_has_arm_i8mm();\n#elif defined(__ARM_ARCH) && defined(__ARM_FEATURE_DOTPROD)\n    return 1;\n#else\n    return 0;\n#endif\n}\n\n"
    "ggml_cpu_has_dotprod")

cartridge_replace_range(_cpu_c
    "int ggml_cpu_has_matmul_int8(void) {"
    "int ggml_cpu_get_sve_cnt(void) {"
    FALSE
    "int ggml_cpu_has_matmul_int8(void) {\n#if defined(__aarch64__)\n    return cartridge_has_arm_i8mm();\n#elif defined(__ARM_ARCH) && defined(__ARM_FEATURE_MATMUL_INT8)\n    return 1;\n#else\n    return 0;\n#endif\n}\n\n"
    "ggml_cpu_has_matmul_int8")

file(WRITE "${CARTRIDGE_GEN_DIR}/ggml-cpu_patched.c" "${_cpu_c}")

# 2. Generate runtime-dispatched ARMv8.2+dotprod+i8mm+fp16 arch/arm/repack.cpp copy.
file(READ "${CARTRIDGE_LLAMA_SRC}/ggml/src/ggml-cpu/arch/arm/repack.cpp" _arm_repack)
string(REPLACE "\r\n" "\n" _arm_repack "${_arm_repack}")
cartridge_replace_once(_arm_repack
    "#include \"../../repack.h\""
    "#include \"repack.h\""
    "arch/arm/repack.cpp repack.h include")
set(_arm_repack_out
"#include \"ArmI8mmRename.h\"\n#line 1 \"${CARTRIDGE_LLAMA_SRC}/ggml/src/ggml-cpu/arch/arm/repack.cpp\"\n${_arm_repack}")
file(WRITE "${CARTRIDGE_GEN_DIR}/arch_arm_repack_i8mm.cpp" "${_arm_repack_out}")

# 3. Patch ggml-cpu/repack.cpp with selective expert cache + runtime i8mm dispatch.
file(READ "${CARTRIDGE_LLAMA_SRC}/ggml/src/ggml-cpu/repack.cpp" _repack)
string(REPLACE "\r\n" "\n" _repack "${_repack}")

cartridge_replace_once(_repack
    "#include \"repack.h\""
    "#include \"repack.h\"\n#include \"ArmCpuFeatures.h\"\n#include \"ArmI8mmDecls.h\""
    "repack.cpp include ArmCpuFeatures and ArmI8mmDecls")

cartridge_replace_once(_repack
    "namespace ggml::cpu::repack {\n// repack"
    "#include \"ExpertCacheRepackHooks.inl\"\n\nnamespace ggml::cpu::repack {\n// repack"
    "repack.cpp include ExpertCacheRepackHooks.inl")

# Runtime dispatch wrappers for ARMv8.2+dotprod+i8mm+fp16 vs ARMv8.0-A baseline.
set(_i8mm_dispatch_list
    "ggml_quantize_mat_q8_0_4x4|cartridge_i8mm_quantize_mat_q8_0_4x4"
    "ggml_quantize_mat_q8_0_4x8|cartridge_i8mm_quantize_mat_q8_0_4x8"
    "ggml_gemv_q1_0_4x4_q8_0|cartridge_i8mm_gemv_q1_0_4x4_q8_0"
    "ggml_gemv_q1_0_4x8_q8_0|cartridge_i8mm_gemv_q1_0_4x8_q8_0"
    "ggml_gemv_q4_0_4x4_q8_0|cartridge_i8mm_gemv_q4_0_4x4_q8_0"
    "ggml_gemv_q4_0_4x8_q8_0|cartridge_i8mm_gemv_q4_0_4x8_q8_0"
    "ggml_gemv_q4_0_8x8_q8_0|cartridge_i8mm_gemv_q4_0_8x8_q8_0"
    "ggml_gemv_q4_K_8x4_q8_K|cartridge_i8mm_gemv_q4_K_8x4_q8_K"
    "ggml_gemv_q4_K_8x8_q8_K|cartridge_i8mm_gemv_q4_K_8x8_q8_K"
    "ggml_gemv_q5_K_8x4_q8_K|cartridge_i8mm_gemv_q5_K_8x4_q8_K"
    "ggml_gemv_q5_K_8x8_q8_K|cartridge_i8mm_gemv_q5_K_8x8_q8_K"
    "ggml_gemv_q6_K_8x4_q8_K|cartridge_i8mm_gemv_q6_K_8x4_q8_K"
    "ggml_gemv_q6_K_8x8_q8_K|cartridge_i8mm_gemv_q6_K_8x8_q8_K"
    "ggml_gemv_iq4_nl_4x4_q8_0|cartridge_i8mm_gemv_iq4_nl_4x4_q8_0"
    "ggml_gemv_mxfp4_4x4_q8_0|cartridge_i8mm_gemv_mxfp4_4x4_q8_0"
    "ggml_gemv_q8_0_4x4_q8_0|cartridge_i8mm_gemv_q8_0_4x4_q8_0"
    "ggml_gemv_q8_0_4x8_q8_0|cartridge_i8mm_gemv_q8_0_4x8_q8_0"
    "ggml_gemm_q1_0_4x4_q8_0|cartridge_i8mm_gemm_q1_0_4x4_q8_0"
    "ggml_gemm_q1_0_4x8_q8_0|cartridge_i8mm_gemm_q1_0_4x8_q8_0"
    "ggml_gemm_q4_0_4x4_q8_0|cartridge_i8mm_gemm_q4_0_4x4_q8_0"
    "ggml_gemm_q4_0_4x8_q8_0|cartridge_i8mm_gemm_q4_0_4x8_q8_0"
    "ggml_gemm_q4_0_8x8_q8_0|cartridge_i8mm_gemm_q4_0_8x8_q8_0"
    "ggml_gemm_q4_K_8x4_q8_K|cartridge_i8mm_gemm_q4_K_8x4_q8_K"
    "ggml_gemm_q4_K_8x8_q8_K|cartridge_i8mm_gemm_q4_K_8x8_q8_K"
    "ggml_gemm_q5_K_8x4_q8_K|cartridge_i8mm_gemm_q5_K_8x4_q8_K"
    "ggml_gemm_q5_K_8x8_q8_K|cartridge_i8mm_gemm_q5_K_8x8_q8_K"
    "ggml_gemm_q6_K_8x4_q8_K|cartridge_i8mm_gemm_q6_K_8x4_q8_K"
    "ggml_gemm_q6_K_8x8_q8_K|cartridge_i8mm_gemm_q6_K_8x8_q8_K"
    "ggml_gemm_iq4_nl_4x4_q8_0|cartridge_i8mm_gemm_iq4_nl_4x4_q8_0"
    "ggml_gemm_mxfp4_4x4_q8_0|cartridge_i8mm_gemm_mxfp4_4x4_q8_0"
    "ggml_gemm_q8_0_4x4_q8_0|cartridge_i8mm_gemm_q8_0_4x4_q8_0"
    "ggml_gemm_q8_0_4x8_q8_0|cartridge_i8mm_gemm_q8_0_4x8_q8_0"
)
foreach(_pair IN LISTS _i8mm_dispatch_list)
    string(REPLACE "|" ";" _parts "${_pair}")
    list(GET _parts 0 _base_sym)
    list(GET _parts 1 _i8mm_sym)
    string(FIND "${_repack}" "${_base_sym}(" _call_pos)
    if(NOT _call_pos EQUAL -1)
        string(REPLACE "${_base_sym}(" "(cartridge_has_arm_i8mm() ? ${_i8mm_sym} : ${_base_sym})(" _repack "${_repack}")
    endif()
endforeach()

set(_mmid_body [=[    void forward_mul_mat_id(ggml_compute_params * params, ggml_tensor * op) {
        const ggml_tensor * src0 = op->src[0];
        const ggml_tensor * src1 = op->src[1];
        const ggml_tensor * ids  = op->src[2];
        ggml_tensor *       dst  = op;

        GGML_TENSOR_BINARY_OP_LOCALS

        const int ith = params->ith;
        const int nth = params->nth;
        GGML_ASSERT(nth <= cartridge_ec::RuntimeState::MAX_THREADS);

        const ggml_from_float_t from_float = ggml_get_type_traits_cpu(PARAM_TYPE)->from_float;

        GGML_ASSERT(nb00 == ggml_type_size(src0->type));
        GGML_ASSERT(nb10 == ggml_type_size(src1->type));
        GGML_ASSERT(nb0 == sizeof(float));
        GGML_ASSERT(nb0 <= nb1);
        GGML_ASSERT(nb1 <= nb2);
        GGML_ASSERT(nb2 <= nb3);
        GGML_ASSERT(ne03 == 1);
        GGML_ASSERT(ne13 == 1);
        GGML_ASSERT(ne3  == 1);
        GGML_ASSERT(src1->type == GGML_TYPE_F32);

        const int n_ids = ids->ne[0];
        const int n_as  = ne02;

        const size_t nbw1 = ggml_row_size(PARAM_TYPE, ne10);
        const size_t nbw2 = nbw1*ne11;
        const size_t nbw3 = nbw2*ne12;

        struct mmid_row_mapping {
            int32_t i1;
            int32_t i2;
        };

        GGML_ASSERT(params->wsize >=
                (GGML_PAD(nbw3, sizeof(int64_t)) +
                 n_as*(ne12 + 1)*sizeof(mmid_row_mapping))
                );

        auto * wdata          = (char *)params->wdata;
        auto * wdata_src1_end = (char *)wdata + GGML_PAD(nbw3, sizeof(int64_t));

        auto * matrix_row_counts = (int64_t *) (wdata_src1_end);
        struct mmid_row_mapping * matrix_rows = (struct mmid_row_mapping *) (matrix_row_counts + n_as);

        for (int64_t i12 = 0; i12 < ne12; ++i12) {
            for (int64_t i11 = ith; i11 < ne11; i11 += nth) {
                from_float((float *)((char *) src1->data + i12 * nb12 + i11 * nb11),
                           (void *)               (wdata + i12 * nbw2 + i11 * nbw1),
                           ne10);
            }
        }

#define MMID_MATRIX_ROW(row_id, i1) matrix_rows[(row_id) * ne12 + (i1)]

        constexpr bool kRepackSupported = cartridge_ec::RepackHelper<BLOC_TYPE, INTER_SIZE, NB_COLS>::supported;
        constexpr bool kGemmSupported =
            (INTER_SIZE == 4 || INTER_SIZE == 8) &&
            (PARAM_TYPE == GGML_TYPE_Q8_0 || PARAM_TYPE == GGML_TYPE_Q8_K);

        auto & ec = cartridge_ec::state();
        const bool selective_active =
            kRepackSupported && (ec.mode.load(std::memory_order_relaxed) == CARTRIDGE_EC_MODE_SELECTIVE);

        if (ith == 0) {
            memset(matrix_row_counts, 0, n_as * sizeof(int64_t));
            for (int32_t iid1 = 0; iid1 < ids->ne[1]; ++iid1) {
                for (int32_t id = 0; id < n_ids; ++id) {
                    const int32_t i02 =
                        *(const int32_t *) ((const char *) ids->data + iid1 * ids->nb[1] + id * ids->nb[0]);
                    GGML_ASSERT(i02 == -1 || (i02 >= 0 && i02 < n_as));
                    if (i02 == -1) {
                        memset((char *) dst->data + id*nb1 + iid1*nb2, 0, ne0*sizeof(float));
                        continue;
                    }
                    MMID_MATRIX_ROW(i02, matrix_row_counts[i02]) = { id, iid1 };
                    matrix_row_counts[i02] += 1;
                }
            }
            if (selective_active) {
                ec.build_plan(src0->data, matrix_row_counts, n_as);
            }
            if constexpr (kGemmSupported) {
                if (selective_active && ec.cfg.use_gemm && ne12 >= 4) {
                    const size_t need = static_cast<size_t>(ne12) * nbw1;
                    if (ec.gemm_q8_packed.size() < need) {
                        ec.gemm_q8_packed.resize(need);
                    }
                }
            }
        }

        ggml_barrier(params->threadpool);

        int64_t src0_cur_start = (ith * ne01) / nth;
        int64_t src0_cur_end   = ((ith + 1) * ne01) / nth;
        src0_cur_start = (src0_cur_start % NB_COLS) ? src0_cur_start + NB_COLS - (src0_cur_start % NB_COLS) : src0_cur_start;
        src0_cur_end   = (src0_cur_end   % NB_COLS) ? src0_cur_end   + NB_COLS - (src0_cur_end   % NB_COLS) : src0_cur_end;
        if (src0_cur_end > ne01) {
            src0_cur_end = ne01;
        }
        const int64_t ncols = (src0_cur_start < src0_cur_end) ? (src0_cur_end - src0_cur_start) : 0;
        const ggml_vec_dot_t raw_vec_dot = ggml_get_type_traits_cpu(src0->type)->vec_dot;

        for (int cur_a = 0; cur_a < n_as; ++cur_a) {
            const int64_t cne1 = matrix_row_counts[cur_a];
            if (cne1 == 0) {
                continue;
            }
            const int64_t nr1 = cne1;
            const char * src0_cur = nullptr;
            bool use_raw = false;
            bool use_stream = false;

            if constexpr (kRepackSupported) {
                if (selective_active) {
                    const auto & pl = ec.plan[cur_a];
                    if (pl.kind == cartridge_ec::PLAN_RAW) {
                        src0_cur = pl.raw_ptr;
                        use_raw = true;
                    } else if (pl.kind == cartridge_ec::PLAN_STREAM) {
                        src0_cur = pl.raw_ptr;
                        use_stream = true;
                    } else if (pl.kind == cartridge_ec::PLAN_POOL_HIT) {
                        src0_cur = pl.dst_ptr;
                    } else {
                        if (ncols > 0) {
                            cartridge_ec::RepackHelper<BLOC_TYPE, INTER_SIZE, NB_COLS>::repack_rows(
                                pl.dst_ptr + src0_cur_start * nb01, pl.raw_ptr, ne00, src0_cur_start, src0_cur_end);
                        }
                        src0_cur = pl.dst_ptr;
                    }
                } else {
                    src0_cur = (const char *) src0->data + cur_a * nb02;
                }
            } else {
                src0_cur = (const char *) src0->data + cur_a * nb02;
            }

            if (use_raw) {
                if (ncols > 0) {
                    for (int64_t ir1 = 0; ir1 < nr1; ++ir1) {
                        const struct mmid_row_mapping rm = MMID_MATRIX_ROW(cur_a, ir1);
                        const int64_t i11 = rm.i1 % ne11;
                        const int64_t i12 = rm.i2;
                        const char * src1_col = wdata + (i11 * nbw1 + i12 * nbw2);
                        float * dst_row = (float *) ((char *) dst->data + (rm.i1 * nb1 + i12 * nb2));
                        for (int64_t ir0 = src0_cur_start; ir0 < src0_cur_end; ++ir0) {
                            raw_vec_dot(ne00, dst_row + ir0, 0, src0_cur + ir0 * nb01, 0, src1_col, 0, 1);
                        }
                    }
                }
                continue;
            }

            if constexpr (kRepackSupported) {
                if (use_stream) {
                    if (ncols > 0) {
                        auto & tile = ec.l1_tile_buf[ith];
                        const size_t tile_bytes = static_cast<size_t>(NB_COLS) * static_cast<size_t>(nb01);
                        if (tile.size() < tile_bytes) {
                            tile.resize(tile_bytes);
                        }
                        for (int64_t r = src0_cur_start; r < src0_cur_end; r += NB_COLS) {
                            cartridge_ec::RepackHelper<BLOC_TYPE, INTER_SIZE, NB_COLS>::repack_rows(
                                tile.data(), src0_cur, ne00, r, r + NB_COLS);
                            for (int64_t ir1 = 0; ir1 < nr1; ++ir1) {
                                const struct mmid_row_mapping rm = MMID_MATRIX_ROW(cur_a, ir1);
                                const int64_t i11 = rm.i1 % ne11;
                                const int64_t i12 = rm.i2;
                                const char * src1_col = wdata + (i11 * nbw1 + i12 * nbw2);
                                gemv<BLOC_TYPE, INTER_SIZE, NB_COLS, PARAM_TYPE>(
                                    ne00, (float *) ((char *) dst->data + (rm.i1 * nb1 + i12 * nb2)) + r, ne01,
                                    tile.data(), src1_col, 1, static_cast<int>(NB_COLS));
                            }
                        }
                    }
                    continue;
                }
            }

            int64_t ir1_start = 0;
            if constexpr (kGemmSupported) {
                if (selective_active && ec.cfg.use_gemm && nr1 >= 4) {
                    const int64_t nr1_aligned = nr1 - (nr1 % 4);
                    const int64_t n_groups = nr1_aligned / 4;
                    auto & gather = ec.gemm_gather_f32[ith];
                    if (static_cast<int64_t>(gather.size()) < 4 * ne10) {
                        gather.resize(static_cast<size_t>(4 * ne10));
                    }
                    char * q8_base = ec.gemm_q8_packed.data();
                    for (int64_t g = ith; g < n_groups; g += nth) {
                        for (int r = 0; r < 4; ++r) {
                            const struct mmid_row_mapping rm = MMID_MATRIX_ROW(cur_a, g * 4 + r);
                            const int64_t i11 = rm.i1 % ne11;
                            const int64_t i12 = rm.i2;
                            std::memcpy(gather.data() + r * ne10,
                                        (const char *) src1->data + i12 * nb12 + i11 * nb11,
                                        static_cast<size_t>(ne10) * sizeof(float));
                        }
                        ggml_quantize_mat_t<INTER_SIZE, PARAM_TYPE>(gather.data(), q8_base + g * 4 * nbw1, 4, ne10);
                    }
                    ggml_barrier(params->threadpool);

                    if (ncols > 0) {
                        auto & tmp_out = ec.gemm_tmp_out[ith];
                        const size_t need_out = static_cast<size_t>(nr1_aligned) * static_cast<size_t>(ncols);
                        if (tmp_out.size() < need_out) {
                            tmp_out.resize(need_out);
                        }
                        gemm<BLOC_TYPE, INTER_SIZE, NB_COLS, PARAM_TYPE>(
                            ne00, tmp_out.data(), static_cast<size_t>(ncols),
                            src0_cur + src0_cur_start * nb01, q8_base,
                            static_cast<int>(nr1_aligned), static_cast<int>(ncols));
                        for (int64_t ir1 = 0; ir1 < nr1_aligned; ++ir1) {
                            const struct mmid_row_mapping rm = MMID_MATRIX_ROW(cur_a, ir1);
                            float * dst_row = (float *) ((char *) dst->data + (rm.i1 * nb1 + rm.i2 * nb2)) + src0_cur_start;
                            std::memcpy(dst_row, tmp_out.data() + ir1 * ncols, static_cast<size_t>(ncols) * sizeof(float));
                        }
                    }
                    ggml_barrier(params->threadpool);
                    ir1_start = nr1_aligned;
                }
            }

            if (ncols > 0) {
                for (int64_t ir1 = ir1_start; ir1 < nr1; ++ir1) {
                    const struct mmid_row_mapping rm = MMID_MATRIX_ROW(cur_a, ir1);
                    const int64_t i11 = rm.i1 % ne11;
                    const int64_t i12 = rm.i2;
                    const char * src1_col = wdata + (i11 * nbw1 + i12 * nbw2);
                    gemv<BLOC_TYPE, INTER_SIZE, NB_COLS, PARAM_TYPE>(
                        ne00, (float *) ((char *) dst->data + (rm.i1 * nb1 + i12 * nb2)) + src0_cur_start, ne01,
                        src0_cur + src0_cur_start * nb01, src1_col, 1, static_cast<int>(ncols));
                }
            }
        }
#undef MMID_MATRIX_ROW
    }
]=])

cartridge_replace_range(_repack
    "    void forward_mul_mat_id(ggml_compute_params * params, ggml_tensor * op) {"
    "#undef MMID_MATRIX_ROW\n    }"
    TRUE
    "${_mmid_body}"
    "forward_mul_mat_id")

set(_alloc_body [=[static void cartridge_ec_custom_set_tensor(ggml_backend_buffer_t buffer, struct ggml_tensor * tensor,
                                             const void * data, size_t offset, size_t size) {
    GGML_UNUSED(buffer);
    GGML_ASSERT(offset == 0);
    GGML_ASSERT(size == ggml_nbytes(tensor));

    const bool supported_3d =
        (ggml_n_dims(tensor) == 3) &&
        (tensor->extra != nullptr) &&
        (tensor->type == GGML_TYPE_Q4_0 || tensor->type == GGML_TYPE_Q4_K ||
         tensor->type == GGML_TYPE_Q5_K || tensor->type == GGML_TYPE_Q6_K ||
         tensor->type == GGML_TYPE_Q8_0 || tensor->type == GGML_TYPE_IQ4_NL ||
         tensor->type == GGML_TYPE_MXFP4);
    if (supported_3d) {
        cartridge_ec::state().register_tensor(tensor->data, size, tensor->ne[2], tensor->nb[2], data);
        return;
    }

    const size_t ps = static_cast<size_t>(sysconf(_SC_PAGESIZE));
    const uintptr_t p_start = reinterpret_cast<uintptr_t>(tensor->data) & ~(ps - 1u);
    const uintptr_t p_end = (reinterpret_cast<uintptr_t>(tensor->data) + size + ps - 1u) & ~(ps - 1u);
    const int mp_rc = mprotect(reinterpret_cast<void *>(p_start), p_end - p_start, PROT_READ | PROT_WRITE);
    GGML_ASSERT(mp_rc == 0);
    auto * tensor_traits = (ggml::cpu::repack::tensor_traits_base *) tensor->extra;
    const int ok = tensor_traits->repack(tensor, data, size);
    GGML_ASSERT(ok == 0);
    cartridge_ec::state().repacked_2d_bytes += size;
}

static ggml_backend_buffer_t ggml_backend_cpu_repack_buffer_type_alloc_buffer(ggml_backend_buffer_type_t buft, size_t size) {
    if (cartridge_ec::state().mode.load(std::memory_order_relaxed) == CARTRIDGE_EC_MODE_SELECTIVE) {
        void * base = mmap(nullptr, size, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_NORESERVE, -1, 0);
        if (base == MAP_FAILED) return nullptr;
        auto * ctx = new cartridge_ec::CustomBufCtx{base, size};
        ggml_backend_buffer_i iface = {};
        iface.free_buffer = cartridge_ec::custom_free_buffer;
        iface.get_base    = cartridge_ec::custom_get_base;
        iface.init_tensor = ggml_backend_cpu_repack_buffer_init_tensor;
        iface.set_tensor  = cartridge_ec_custom_set_tensor;
        iface.clear       = cartridge_ec::custom_clear;
        return ggml_backend_buffer_init(buft, iface, ctx, size);
    }

    ggml_backend_buffer_t buffer = ggml_backend_buft_alloc_buffer(ggml_backend_cpu_buffer_type(), size);

    if (buffer == nullptr) {
        return nullptr;
    }

    buffer->buft              = buft;
    buffer->iface.init_tensor = ggml_backend_cpu_repack_buffer_init_tensor;
    buffer->iface.set_tensor  = ggml_backend_cpu_repack_buffer_set_tensor;
    buffer->iface.get_tensor  = nullptr;
    buffer->iface.cpy_tensor  = nullptr;
    return buffer;
}
]=])

cartridge_replace_range(_repack
    "static ggml_backend_buffer_t ggml_backend_cpu_repack_buffer_type_alloc_buffer("
    "\nstatic size_t ggml_backend_cpu_repack_buffer_type_get_alignment("
    FALSE
    "${_alloc_body}"
    "ggml_backend_cpu_repack_buffer_type_alloc_buffer")

cartridge_replace_once(_repack
    "    bool supports_op(ggml_backend_dev_t, const struct ggml_tensor * op) override {\n        if (    op->op == GGML_OP_MUL_MAT &&"
    "    bool supports_op(ggml_backend_dev_t, const struct ggml_tensor * op) override {\n        if (cartridge_ec::state().mode.load(std::memory_order_relaxed) == CARTRIDGE_EC_MODE_KLEIDIAI_ONLY && op->op == GGML_OP_MUL_MAT_ID) {\n            return false;\n        }\n        if (    op->op == GGML_OP_MUL_MAT &&"
    "supports_op")

file(WRITE "${CARTRIDGE_GEN_DIR}/repack_patched.cpp" "${_repack}")
message(STATUS "Cartridge patched ggml-cpu sources written to ${CARTRIDGE_GEN_DIR}")
