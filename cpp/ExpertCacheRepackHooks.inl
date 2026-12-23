// Included exclusively inside CMake-generated repack_patched.cpp right before
// `namespace ggml::cpu::repack {` so all make_block_* helpers are visible.

#include "ExpertCacheInternal.h"

#include <sys/mman.h>
#include <unistd.h>

namespace cartridge_ec {

template <typename SRC_BLK, typename DST_BLK, int64_t QK, int64_t NB_COLS, int64_t INTER_SIZE, typename MakeFn>
static inline void repack_rows_generic(
    void* GGML_RESTRICT dst_at_row_start,
    const void* GGML_RESTRICT raw_slice,
    int64_t ne00,
    int64_t row_start,
    int64_t row_end,
    MakeFn make_fn) {
    static_assert(sizeof(DST_BLK) == static_cast<size_t>(NB_COLS) * sizeof(SRC_BLK),
                  "Interleaved block size must match NB_COLS * raw block size");
    const int64_t nblocks = ne00 / QK;
    const SRC_BLK* src = reinterpret_cast<const SRC_BLK*>(raw_slice) + row_start * nblocks;
    DST_BLK* dst = reinterpret_cast<DST_BLK*>(dst_at_row_start);
    SRC_BLK tmp[NB_COLS];
    for (int64_t b = row_start; b < row_end; b += NB_COLS) {
        for (int64_t x = 0; x < nblocks; ++x) {
            for (int i = 0; i < NB_COLS; ++i) {
                tmp[i] = src[x + i * nblocks];
            }
            *dst++ = make_fn(tmp, INTER_SIZE);
        }
        src += NB_COLS * nblocks;
    }
}

static inline void repack_rows_q4_Kx8_fast(
    void* GGML_RESTRICT dst_at_row_start,
    const void* GGML_RESTRICT raw_slice,
    int64_t ne00,
    int64_t row_start,
    int64_t row_end) {
    const int64_t nblocks = ne00 / QK_K;
    const block_q4_K* src_base = reinterpret_cast<const block_q4_K*>(raw_slice) + row_start * nblocks;
    block_q4_Kx8* dst = reinterpret_cast<block_q4_Kx8*>(dst_at_row_start);

    for (int64_t b = row_start; b < row_end; b += 8) {
        for (int64_t x = 0; x < nblocks; ++x) {
            const block_q4_K* r0 = src_base + x + 0 * nblocks;
            const block_q4_K* r1 = src_base + x + 1 * nblocks;
            const block_q4_K* r2 = src_base + x + 2 * nblocks;
            const block_q4_K* r3 = src_base + x + 3 * nblocks;
            const block_q4_K* r4 = src_base + x + 4 * nblocks;
            const block_q4_K* r5 = src_base + x + 5 * nblocks;
            const block_q4_K* r6 = src_base + x + 6 * nblocks;
            const block_q4_K* r7 = src_base + x + 7 * nblocks;

            dst->d[0] = r0->GGML_COMMON_AGGR_U.GGML_COMMON_AGGR_S.d;
            dst->d[1] = r1->GGML_COMMON_AGGR_U.GGML_COMMON_AGGR_S.d;
            dst->d[2] = r2->GGML_COMMON_AGGR_U.GGML_COMMON_AGGR_S.d;
            dst->d[3] = r3->GGML_COMMON_AGGR_U.GGML_COMMON_AGGR_S.d;
            dst->d[4] = r4->GGML_COMMON_AGGR_U.GGML_COMMON_AGGR_S.d;
            dst->d[5] = r5->GGML_COMMON_AGGR_U.GGML_COMMON_AGGR_S.d;
            dst->d[6] = r6->GGML_COMMON_AGGR_U.GGML_COMMON_AGGR_S.d;
            dst->d[7] = r7->GGML_COMMON_AGGR_U.GGML_COMMON_AGGR_S.d;

            dst->dmin[0] = r0->GGML_COMMON_AGGR_U.GGML_COMMON_AGGR_S.dmin;
            dst->dmin[1] = r1->GGML_COMMON_AGGR_U.GGML_COMMON_AGGR_S.dmin;
            dst->dmin[2] = r2->GGML_COMMON_AGGR_U.GGML_COMMON_AGGR_S.dmin;
            dst->dmin[3] = r3->GGML_COMMON_AGGR_U.GGML_COMMON_AGGR_S.dmin;
            dst->dmin[4] = r4->GGML_COMMON_AGGR_U.GGML_COMMON_AGGR_S.dmin;
            dst->dmin[5] = r5->GGML_COMMON_AGGR_U.GGML_COMMON_AGGR_S.dmin;
            dst->dmin[6] = r6->GGML_COMMON_AGGR_U.GGML_COMMON_AGGR_S.dmin;
            dst->dmin[7] = r7->GGML_COMMON_AGGR_U.GGML_COMMON_AGGR_S.dmin;

            const block_q4_K* rows[8] = {r0, r1, r2, r3, r4, r5, r6, r7};
            uint8_t* dst_sc = dst->scales;
            for (int i = 0; i < 4; ++i) {
                uint8_t s0 = rows[0]->scales[i] & 63, m0 = rows[0]->scales[i + 4] & 63;
                uint8_t s1 = rows[1]->scales[i] & 63, m1 = rows[1]->scales[i + 4] & 63;
                uint8_t s2 = rows[2]->scales[i] & 63, m2 = rows[2]->scales[i + 4] & 63;
                uint8_t s3 = rows[3]->scales[i] & 63, m3 = rows[3]->scales[i + 4] & 63;
                uint8_t s4 = rows[4]->scales[i] & 63, m4 = rows[4]->scales[i + 4] & 63;
                uint8_t s5 = rows[5]->scales[i] & 63, m5 = rows[5]->scales[i + 4] & 63;
                uint8_t s6 = rows[6]->scales[i] & 63, m6 = rows[6]->scales[i + 4] & 63;
                uint8_t s7 = rows[7]->scales[i] & 63, m7 = rows[7]->scales[i + 4] & 63;
                dst_sc[i * 12 + 0] = s0 + ((s4 & 48) << 2);
                dst_sc[i * 12 + 1] = s1 + ((s5 & 48) << 2);
                dst_sc[i * 12 + 2] = s2 + ((s6 & 48) << 2);
                dst_sc[i * 12 + 3] = s3 + ((s7 & 48) << 2);
                dst_sc[i * 12 + 4] = m0 + ((m4 & 48) << 2);
                dst_sc[i * 12 + 5] = m1 + ((m5 & 48) << 2);
                dst_sc[i * 12 + 6] = m2 + ((m6 & 48) << 2);
                dst_sc[i * 12 + 7] = m3 + ((m7 & 48) << 2);
                dst_sc[i * 12 + 8] = (s4 & 15) + ((m4 & 15) << 4);
                dst_sc[i * 12 + 9] = (s5 & 15) + ((m5 & 15) << 4);
                dst_sc[i * 12 + 10] = (s6 & 15) + ((m6 & 15) << 4);
                dst_sc[i * 12 + 11] = (s7 & 15) + ((m7 & 15) << 4);
            }
            for (int i = 0; i < 4; ++i) {
                uint8_t s0 = ((rows[0]->scales[i] & 192) >> 2) | (rows[0]->scales[i + 8] & 15);
                uint8_t m0 = ((rows[0]->scales[i + 4] & 192) >> 2) | ((rows[0]->scales[i + 8] & 240) >> 4);
                uint8_t s1 = ((rows[1]->scales[i] & 192) >> 2) | (rows[1]->scales[i + 8] & 15);
                uint8_t m1 = ((rows[1]->scales[i + 4] & 192) >> 2) | ((rows[1]->scales[i + 8] & 240) >> 4);
                uint8_t s2 = ((rows[2]->scales[i] & 192) >> 2) | (rows[2]->scales[i + 8] & 15);
                uint8_t m2 = ((rows[2]->scales[i + 4] & 192) >> 2) | ((rows[2]->scales[i + 8] & 240) >> 4);
                uint8_t s3 = ((rows[3]->scales[i] & 192) >> 2) | (rows[3]->scales[i + 8] & 15);
                uint8_t m3 = ((rows[3]->scales[i + 4] & 192) >> 2) | ((rows[3]->scales[i + 8] & 240) >> 4);
                uint8_t s4 = ((rows[4]->scales[i] & 192) >> 2) | (rows[4]->scales[i + 8] & 15);
                uint8_t m4 = ((rows[4]->scales[i + 4] & 192) >> 2) | ((rows[4]->scales[i + 8] & 240) >> 4);
                uint8_t s5 = ((rows[5]->scales[i] & 192) >> 2) | (rows[5]->scales[i + 8] & 15);
                uint8_t m5 = ((rows[5]->scales[i + 4] & 192) >> 2) | ((rows[5]->scales[i + 8] & 240) >> 4);
                uint8_t s6 = ((rows[6]->scales[i] & 192) >> 2) | (rows[6]->scales[i + 8] & 15);
                uint8_t m6 = ((rows[6]->scales[i + 4] & 192) >> 2) | ((rows[6]->scales[i + 8] & 240) >> 4);
                uint8_t s7 = ((rows[7]->scales[i] & 192) >> 2) | (rows[7]->scales[i + 8] & 15);
                uint8_t m7 = ((rows[7]->scales[i + 4] & 192) >> 2) | ((rows[7]->scales[i + 8] & 240) >> 4);
                dst_sc[i * 12 + 48] = (s0 & 63) + ((s4 & 48) << 2);
                dst_sc[i * 12 + 49] = (s1 & 63) + ((s5 & 48) << 2);
                dst_sc[i * 12 + 50] = (s2 & 63) + ((s6 & 48) << 2);
                dst_sc[i * 12 + 51] = (s3 & 63) + ((s7 & 48) << 2);
                dst_sc[i * 12 + 52] = (m0 & 63) + ((m4 & 48) << 2);
                dst_sc[i * 12 + 53] = (m1 & 63) + ((m5 & 48) << 2);
                dst_sc[i * 12 + 54] = (m2 & 63) + ((m6 & 48) << 2);
                dst_sc[i * 12 + 55] = (m3 & 63) + ((m7 & 48) << 2);
                dst_sc[i * 12 + 56] = (s4 & 15) + ((m4 & 15) << 4);
                dst_sc[i * 12 + 57] = (s5 & 15) + ((m5 & 15) << 4);
                dst_sc[i * 12 + 58] = (s6 & 15) + ((m6 & 15) << 4);
                dst_sc[i * 12 + 59] = (s7 & 15) + ((m7 & 15) << 4);
            }
            uint64_t* dst_q = reinterpret_cast<uint64_t*>(dst->qs);
            #pragma unroll
            for (int c = 0; c < 16; ++c) {
                uint64_t v0, v1, v2, v3, v4, v5, v6, v7;
                std::memcpy(&v0, r0->qs + c * 8, 8);
                std::memcpy(&v1, r1->qs + c * 8, 8);
                std::memcpy(&v2, r2->qs + c * 8, 8);
                std::memcpy(&v3, r3->qs + c * 8, 8);
                std::memcpy(&v4, r4->qs + c * 8, 8);
                std::memcpy(&v5, r5->qs + c * 8, 8);
                std::memcpy(&v6, r6->qs + c * 8, 8);
                std::memcpy(&v7, r7->qs + c * 8, 8);
                dst_q[c * 8 + 0] = v0;
                dst_q[c * 8 + 1] = v1;
                dst_q[c * 8 + 2] = v2;
                dst_q[c * 8 + 3] = v3;
                dst_q[c * 8 + 4] = v4;
                dst_q[c * 8 + 5] = v5;
                dst_q[c * 8 + 6] = v6;
                dst_q[c * 8 + 7] = v7;
            }
            ++dst;
        }
        src_base += 8 * nblocks;
    }
}

static inline void repack_rows_q6_Kx8_fast(
    void* GGML_RESTRICT dst_at_row_start,
    const void* GGML_RESTRICT raw_slice,
    int64_t ne00,
    int64_t row_start,
    int64_t row_end) {
    const int64_t nblocks = ne00 / QK_K;
    const block_q6_K* src_base = reinterpret_cast<const block_q6_K*>(raw_slice) + row_start * nblocks;
    block_q6_Kx8* dst = reinterpret_cast<block_q6_Kx8*>(dst_at_row_start);

    for (int64_t b = row_start; b < row_end; b += 8) {
        for (int64_t x = 0; x < nblocks; ++x) {
            const block_q6_K* r0 = src_base + x + 0 * nblocks;
            const block_q6_K* r1 = src_base + x + 1 * nblocks;
            const block_q6_K* r2 = src_base + x + 2 * nblocks;
            const block_q6_K* r3 = src_base + x + 3 * nblocks;
            const block_q6_K* r4 = src_base + x + 4 * nblocks;
            const block_q6_K* r5 = src_base + x + 5 * nblocks;
            const block_q6_K* r6 = src_base + x + 6 * nblocks;
            const block_q6_K* r7 = src_base + x + 7 * nblocks;

            dst->d[0] = r0->d; dst->d[1] = r1->d; dst->d[2] = r2->d; dst->d[3] = r3->d;
            dst->d[4] = r4->d; dst->d[5] = r5->d; dst->d[6] = r6->d; dst->d[7] = r7->d;

            uint64_t* dst_ql = reinterpret_cast<uint64_t*>(dst->ql);
            #pragma unroll
            for (int c = 0; c < 16; ++c) {
                uint64_t v0, v1, v2, v3, v4, v5, v6, v7;
                std::memcpy(&v0, r0->ql + c * 8, 8);
                std::memcpy(&v1, r1->ql + c * 8, 8);
                std::memcpy(&v2, r2->ql + c * 8, 8);
                std::memcpy(&v3, r3->ql + c * 8, 8);
                std::memcpy(&v4, r4->ql + c * 8, 8);
                std::memcpy(&v5, r5->ql + c * 8, 8);
                std::memcpy(&v6, r6->ql + c * 8, 8);
                std::memcpy(&v7, r7->ql + c * 8, 8);
                dst_ql[c * 8 + 0] = v0; dst_ql[c * 8 + 1] = v1; dst_ql[c * 8 + 2] = v2; dst_ql[c * 8 + 3] = v3;
                dst_ql[c * 8 + 4] = v4; dst_ql[c * 8 + 5] = v5; dst_ql[c * 8 + 6] = v6; dst_ql[c * 8 + 7] = v7;
            }
            uint64_t* dst_qh = reinterpret_cast<uint64_t*>(dst->qh);
            #pragma unroll
            for (int c = 0; c < 8; ++c) {
                uint64_t v0, v1, v2, v3, v4, v5, v6, v7;
                std::memcpy(&v0, r0->qh + c * 8, 8);
                std::memcpy(&v1, r1->qh + c * 8, 8);
                std::memcpy(&v2, r2->qh + c * 8, 8);
                std::memcpy(&v3, r3->qh + c * 8, 8);
                std::memcpy(&v4, r4->qh + c * 8, 8);
                std::memcpy(&v5, r5->qh + c * 8, 8);
                std::memcpy(&v6, r6->qh + c * 8, 8);
                std::memcpy(&v7, r7->qh + c * 8, 8);
                dst_qh[c * 8 + 0] = v0; dst_qh[c * 8 + 1] = v1; dst_qh[c * 8 + 2] = v2; dst_qh[c * 8 + 3] = v3;
                dst_qh[c * 8 + 4] = v4; dst_qh[c * 8 + 5] = v5; dst_qh[c * 8 + 6] = v6; dst_qh[c * 8 + 7] = v7;
            }
            for (int j = 0; j < 16; ++j) {
                dst->scales[j * 8 + 0] = r0->scales[j];
                dst->scales[j * 8 + 1] = r1->scales[j];
                dst->scales[j * 8 + 2] = r2->scales[j];
                dst->scales[j * 8 + 3] = r3->scales[j];
                dst->scales[j * 8 + 4] = r4->scales[j];
                dst->scales[j * 8 + 5] = r5->scales[j];
                dst->scales[j * 8 + 6] = r6->scales[j];
                dst->scales[j * 8 + 7] = r7->scales[j];
            }
            ++dst;
        }
        src_base += 8 * nblocks;
    }
}

template <typename BLOC_TYPE, int64_t INTER_SIZE, int64_t NB_COLS>
struct RepackHelper {
    static constexpr bool supported = false;
    static inline void repack_rows(void*, const void*, int64_t, int64_t, int64_t) {
        GGML_ASSERT(false && "Unsupported quant format for selective repack");
    }
};

template <> struct RepackHelper<block_q4_0, 4, 4> {
    static constexpr bool supported = true;
    static inline void repack_rows(void* dst, const void* raw, int64_t ne00, int64_t rs, int64_t re) {
        repack_rows_generic<block_q4_0, block_q4_0x4, QK4_0, 4, 4>(dst, raw, ne00, rs, re, make_block_q4_0x4);
    }
};
template <> struct RepackHelper<block_q4_0, 8, 4> {
    static constexpr bool supported = true;
    static inline void repack_rows(void* dst, const void* raw, int64_t ne00, int64_t rs, int64_t re) {
        repack_rows_generic<block_q4_0, block_q4_0x4, QK4_0, 4, 8>(dst, raw, ne00, rs, re, make_block_q4_0x4);
    }
};
template <> struct RepackHelper<block_q4_0, 8, 8> {
    static constexpr bool supported = true;
    static inline void repack_rows(void* dst, const void* raw, int64_t ne00, int64_t rs, int64_t re) {
        repack_rows_generic<block_q4_0, block_q4_0x8, QK4_0, 8, 8>(dst, raw, ne00, rs, re, make_block_q4_0x8);
    }
};
template <> struct RepackHelper<block_q4_K, 4, 8> {
    static constexpr bool supported = true;
    static inline void repack_rows(void* dst, const void* raw, int64_t ne00, int64_t rs, int64_t re) {
        repack_rows_generic<block_q4_K, block_q4_Kx8, QK_K, 8, 4>(dst, raw, ne00, rs, re, make_block_q4_Kx8);
    }
};
template <> struct RepackHelper<block_q4_K, 8, 8> {
    static constexpr bool supported = true;
    static inline void repack_rows(void* dst, const void* raw, int64_t ne00, int64_t rs, int64_t re) {
        if (state().cfg.fast_krepack) repack_rows_q4_Kx8_fast(dst, raw, ne00, rs, re);
        else repack_rows_generic<block_q4_K, block_q4_Kx8, QK_K, 8, 8>(dst, raw, ne00, rs, re, make_block_q4_Kx8);
    }
};
template <> struct RepackHelper<block_q5_K, 4, 8> {
    static constexpr bool supported = true;
    static inline void repack_rows(void* dst, const void* raw, int64_t ne00, int64_t rs, int64_t re) {
        repack_rows_generic<block_q5_K, block_q5_Kx8, QK_K, 8, 4>(dst, raw, ne00, rs, re, make_block_q5_Kx8);
    }
};
template <> struct RepackHelper<block_q5_K, 8, 8> {
    static constexpr bool supported = true;
    static inline void repack_rows(void* dst, const void* raw, int64_t ne00, int64_t rs, int64_t re) {
        repack_rows_generic<block_q5_K, block_q5_Kx8, QK_K, 8, 8>(dst, raw, ne00, rs, re, make_block_q5_Kx8);
    }
};
template <> struct RepackHelper<block_q6_K, 4, 8> {
    static constexpr bool supported = true;
    static inline void repack_rows(void* dst, const void* raw, int64_t ne00, int64_t rs, int64_t re) {
        repack_rows_generic<block_q6_K, block_q6_Kx8, QK_K, 8, 4>(dst, raw, ne00, rs, re, make_block_q6_Kx8);
    }
};
template <> struct RepackHelper<block_q6_K, 8, 8> {
    static constexpr bool supported = true;
    static inline void repack_rows(void* dst, const void* raw, int64_t ne00, int64_t rs, int64_t re) {
        if (state().cfg.fast_krepack) repack_rows_q6_Kx8_fast(dst, raw, ne00, rs, re);
        else repack_rows_generic<block_q6_K, block_q6_Kx8, QK_K, 8, 8>(dst, raw, ne00, rs, re, make_block_q6_Kx8);
    }
};
template <> struct RepackHelper<block_q8_0, 4, 4> {
    static constexpr bool supported = true;
    static inline void repack_rows(void* dst, const void* raw, int64_t ne00, int64_t rs, int64_t re) {
        repack_rows_generic<block_q8_0, block_q8_0x4, QK8_0, 4, 4>(dst, raw, ne00, rs, re, make_block_q8_0x4);
    }
};
template <> struct RepackHelper<block_q8_0, 8, 4> {
    static constexpr bool supported = true;
    static inline void repack_rows(void* dst, const void* raw, int64_t ne00, int64_t rs, int64_t re) {
        repack_rows_generic<block_q8_0, block_q8_0x4, QK8_0, 4, 8>(dst, raw, ne00, rs, re, make_block_q8_0x4);
    }
};
template <> struct RepackHelper<block_iq4_nl, 4, 4> {
    static constexpr bool supported = true;
    static inline void repack_rows(void* dst, const void* raw, int64_t ne00, int64_t rs, int64_t re) {
        repack_rows_generic<block_iq4_nl, block_iq4_nlx4, QK4_NL, 4, 4>(dst, raw, ne00, rs, re, make_block_iq4_nlx4);
    }
};
template <> struct RepackHelper<block_mxfp4, 4, 4> {
    static constexpr bool supported = true;
    static inline void repack_rows(void* dst, const void* raw, int64_t ne00, int64_t rs, int64_t re) {
        repack_rows_generic<block_mxfp4, block_mxfp4x4, QK_MXFP4, 4, 4>(dst, raw, ne00, rs, re, make_block_mxfp4x4);
    }
};

struct CustomBufCtx {
    void* base = nullptr;
    size_t size = 0;
};

static void custom_free_buffer(ggml_backend_buffer_t buffer) {
    auto* ctx = static_cast<CustomBufCtx*>(buffer->context);
    if (!ctx) return;
    state().reset_pool();
    if (ctx->base && ctx->base != MAP_FAILED && ctx->size > 0) {
        munmap(ctx->base, ctx->size);
    }
    delete ctx;
}

static void* custom_get_base(ggml_backend_buffer_t buffer) {
    auto* ctx = static_cast<CustomBufCtx*>(buffer->context);
    return ctx ? ctx->base : nullptr;
}

static void custom_clear(ggml_backend_buffer_t buffer, uint8_t value) {
    GGML_UNUSED(buffer);
    GGML_UNUSED(value);
}

}  // namespace cartridge_ec
