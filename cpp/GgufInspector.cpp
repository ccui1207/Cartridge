#include "GgufInspector.h"

#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <set>
#include <sys/stat.h>
#include <vector>

namespace {

constexpr uint32_t kGgufMagic = 0x46554747u;  // "GGUF" LE
constexpr size_t kMaxStringBytes = 16u * 1024u * 1024u;
constexpr uint32_t kMaxDims = 8u;

// Matches ggml_type values in pinned third_party/llama.cpp/ggml/include/ggml.h.
enum GgmlTypeId : uint32_t {
    kTypeF32 = 0,
    kTypeF16 = 1,
    kTypeQ4_0 = 2,
    kTypeQ4_1 = 3,
    kTypeQ5_0 = 6,
    kTypeQ5_1 = 7,
    kTypeQ8_0 = 8,
    kTypeQ8_1 = 9,
    kTypeQ2_K = 10,
    kTypeQ3_K = 11,
    kTypeQ4_K = 12,
    kTypeQ5_K = 13,
    kTypeQ6_K = 14,
    kTypeQ8_K = 15,
    kTypeIQ2_XXS = 16,
    kTypeIQ2_XS = 17,
    kTypeIQ3_XXS = 18,
    kTypeIQ1_S = 19,
    kTypeIQ4_NL = 20,
    kTypeIQ3_S = 21,
    kTypeIQ2_S = 22,
    kTypeIQ4_XS = 23,
    kTypeI8 = 24,
    kTypeI16 = 25,
    kTypeI32 = 26,
    kTypeI64 = 27,
    kTypeF64 = 28,
    kTypeIQ1_M = 29,
    kTypeBF16 = 30,
    kTypeTQ1_0 = 34,
    kTypeTQ2_0 = 35,
    kTypeMXFP4 = 39,
};

struct TypeGeom {
    uint64_t blck_size = 0;
    uint64_t type_size = 0;
    const char* name = "UNKNOWN";
    bool repack_3d_supported = false;
    bool is_k_quant = false;
    uint64_t row_align = 4;
};

TypeGeom typeGeom(uint32_t t) {
    switch (t) {
        case kTypeF32: return {1, 4, "F32", false, false, 1};
        case kTypeF16: return {1, 2, "F16", false, false, 1};
        case kTypeBF16: return {1, 2, "BF16", false, false, 1};
        case kTypeI8: return {1, 1, "I8", false, false, 1};
        case kTypeI16: return {1, 2, "I16", false, false, 1};
        case kTypeI32: return {1, 4, "I32", false, false, 1};
        case kTypeI64: return {1, 8, "I64", false, false, 1};
        case kTypeF64: return {1, 8, "F64", false, false, 1};
        case kTypeQ4_0: return {32, 18, "Q4_0", true, false, 4};
        case kTypeQ4_1: return {32, 20, "Q4_1", false, false, 4};
        case kTypeQ5_0: return {32, 22, "Q5_0", false, false, 4};
        case kTypeQ5_1: return {32, 24, "Q5_1", false, false, 4};
        case kTypeQ8_0: return {32, 34, "Q8_0", true, false, 4};
        case kTypeQ8_1: return {32, 36, "Q8_1", false, false, 4};
        case kTypeQ2_K: return {256, 84, "Q2_K", false, true, 8};
        case kTypeQ3_K: return {256, 110, "Q3_K", false, true, 8};
        case kTypeQ4_K: return {256, 144, "Q4_K", true, true, 8};
        case kTypeQ5_K: return {256, 176, "Q5_K", true, true, 8};
        case kTypeQ6_K: return {256, 210, "Q6_K", true, true, 8};
        case kTypeQ8_K: return {256, 292, "Q8_K", false, true, 8};
        case kTypeIQ2_XXS: return {256, 66, "IQ2_XXS", false, true, 8};
        case kTypeIQ2_XS: return {256, 74, "IQ2_XS", false, true, 8};
        case kTypeIQ3_XXS: return {256, 98, "IQ3_XXS", false, true, 8};
        case kTypeIQ1_S: return {256, 50, "IQ1_S", false, true, 8};
        case kTypeIQ4_NL: return {32, 18, "IQ4_NL", true, false, 4};
        case kTypeIQ3_S: return {256, 110, "IQ3_S", false, true, 8};
        case kTypeIQ2_S: return {256, 82, "IQ2_S", false, true, 8};
        case kTypeIQ4_XS: return {256, 136, "IQ4_XS", false, true, 8};
        case kTypeIQ1_M: return {256, 56, "IQ1_M", false, true, 8};
        case kTypeTQ1_0: return {256, 54, "TQ1_0", false, false, 4};
        case kTypeTQ2_0: return {256, 66, "TQ2_0", false, false, 4};
        case kTypeMXFP4: return {32, 17, "MXFP4", true, false, 4};
        default: return {0, 0, "UNKNOWN", false, false, 1};
    }
}

uint64_t tensorByteSize(uint32_t type_id, const uint64_t* ne, uint32_t n_dims) {
    if (n_dims == 0) {
        return 0;
    }
    const TypeGeom g = typeGeom(type_id);
    if (g.blck_size == 0 || g.type_size == 0) {
        return 0;
    }
    const uint64_t ne0 = ne[0];
    if (ne0 % g.blck_size != 0) {
        return 0;
    }
    uint64_t bytes = (ne0 / g.blck_size) * g.type_size;
    for (uint32_t d = 1; d < n_dims; ++d) {
        bytes *= ne[d];
    }
    return bytes;
}

bool readExact(FILE* f, void* dst, size_t n) {
    return n == 0 || std::fread(dst, 1, n, f) == n;
}

bool skipBytes(FILE* f, uint64_t n) {
    if (n == 0) {
        return true;
    }
#if defined(_WIN32)
    return _fseeki64(f, static_cast<long long>(n), SEEK_CUR) == 0;
#else
    return fseeko(f, static_cast<off_t>(n), SEEK_CUR) == 0;
#endif
}

template <typename T>
bool readPod(FILE* f, T* out) {
    return readExact(f, out, sizeof(T));
}

bool readString(FILE* f, std::string* out) {
    uint64_t len = 0;
    if (!readPod(f, &len) || len > kMaxStringBytes) {
        return false;
    }
    out->resize(static_cast<size_t>(len));
    if (len > 0 && !readExact(f, out->data(), static_cast<size_t>(len))) {
        return false;
    }
    return true;
}

uint64_t scalarValueSize(uint32_t vtype) {
    switch (vtype) {
        case 0: case 1: case 7: return 1;  // U8, I8, BOOL
        case 2: case 3: return 2;          // U16, I16
        case 4: case 5: case 6: return 4;  // U32, I32, F32
        case 10: case 11: case 12: return 8;  // U64, I64, F64
        default: return 0;
    }
}

bool skipMetadataValue(FILE* f, uint32_t vtype) {
    if (vtype == 8) {  // STRING
        uint64_t len = 0;
        if (!readPod(f, &len) || len > kMaxStringBytes) {
            return false;
        }
        return skipBytes(f, len);
    }
    if (vtype == 9) {  // ARRAY
        uint32_t elem_type = 0;
        uint64_t count = 0;
        if (!readPod(f, &elem_type) || !readPod(f, &count)) {
            return false;
        }
        const uint64_t elem_size = scalarValueSize(elem_type);
        if (elem_size > 0) {
            return skipBytes(f, elem_size * count);
        }
        for (uint64_t i = 0; i < count; ++i) {
            if (!skipMetadataValue(f, elem_type)) {
                return false;
            }
        }
        return true;
    }
    const uint64_t sz = scalarValueSize(vtype);
    if (sz == 0) {
        return false;
    }
    return skipBytes(f, sz);
}

bool readUintMeta(FILE* f, uint32_t vtype, uint64_t* out) {
    switch (vtype) {
        case 0: { uint8_t v = 0; if (!readPod(f, &v)) return false; *out = v; return true; }
        case 1: { int8_t v = 0; if (!readPod(f, &v)) return false; *out = v > 0 ? static_cast<uint64_t>(v) : 0; return true; }
        case 2: { uint16_t v = 0; if (!readPod(f, &v)) return false; *out = v; return true; }
        case 3: { int16_t v = 0; if (!readPod(f, &v)) return false; *out = v > 0 ? static_cast<uint64_t>(v) : 0; return true; }
        case 4: { uint32_t v = 0; if (!readPod(f, &v)) return false; *out = v; return true; }
        case 5: { int32_t v = 0; if (!readPod(f, &v)) return false; *out = v > 0 ? static_cast<uint64_t>(v) : 0; return true; }
        case 10: { return readPod(f, out); }
        case 11: { int64_t v = 0; if (!readPod(f, &v)) return false; *out = v > 0 ? static_cast<uint64_t>(v) : 0; return true; }
        default: return skipMetadataValue(f, vtype);
    }
}

bool endsWith(const std::string& s, const char* suffix) {
    const size_t n = std::strlen(suffix);
    return s.size() >= n && s.compare(s.size() - n, n, suffix) == 0;
}

uint64_t fileSizeBytes(const std::string& path) {
#if defined(_WIN32)
    struct _stat64 st{};
    if (_stat64(path.c_str(), &st) != 0 || st.st_size < 0) {
        return 0;
    }
    return static_cast<uint64_t>(st.st_size);
#else
    struct stat st{};
    if (stat(path.c_str(), &st) != 0 || st.st_size < 0) {
        return 0;
    }
    return static_cast<uint64_t>(st.st_size);
#endif
}

std::vector<std::string> discoverSplitShards(const std::string& path) {
    // Pattern: <prefix>-00001-of-0000N.gguf (5-digit index and total).
    const std::string ext = ".gguf";
    if (!endsWith(path, ext.c_str()) || path.size() < 24) {
        return {path};
    }
    const size_t ext_pos = path.size() - ext.size();
    const std::string of_marker = "-of-";
    if (ext_pos < 14) {
        return {path};
    }
    const size_t total_pos = ext_pos - 5;
    if (total_pos < of_marker.size() + 6) {
        return {path};
    }
    if (path.compare(total_pos - of_marker.size(), of_marker.size(), of_marker) != 0) {
        return {path};
    }
    const size_t idx_pos = total_pos - of_marker.size() - 5;
    if (idx_pos == 0 || path[idx_pos - 1] != '-') {
        return {path};
    }
    for (size_t i = 0; i < 5; ++i) {
        if (path[idx_pos + i] < '0' || path[idx_pos + i] > '9' ||
            path[total_pos + i] < '0' || path[total_pos + i] > '9') {
            return {path};
        }
    }
    const int total = std::atoi(path.substr(total_pos, 5).c_str());
    if (total <= 1 || total > 64) {
        return {path};
    }
    const std::string prefix = path.substr(0, idx_pos);
    std::vector<std::string> shards;
    shards.reserve(static_cast<size_t>(total));
    for (int i = 1; i <= total; ++i) {
        char buf[32];
        std::snprintf(buf, sizeof(buf), "%05d-of-%05d.gguf", i, total);
        const std::string candidate = prefix + buf;
        if (fileSizeBytes(candidate) == 0) {
            return {path};
        }
        shards.push_back(candidate);
    }
    return shards;
}

bool isExpertTensorName(const std::string& name) {
    return endsWith(name, "_exps.weight");
}

bool inspectOneShard(
    const std::string& shard_path,
    GgufModelSummary* out,
    std::set<std::string>* expert_types,
    bool* saw_any_3d_unsupported) {
    FILE* f = std::fopen(shard_path.c_str(), "rb");
    if (!f) {
        out->error = "cannot open shard: " + shard_path;
        return false;
    }

    uint32_t magic = 0;
    uint32_t version = 0;
    uint64_t tensor_count = 0;
    uint64_t kv_count = 0;
    if (!readPod(f, &magic) || magic != kGgufMagic ||
        !readPod(f, &version) || (version != 2 && version != 3) ||
        !readPod(f, &tensor_count) || !readPod(f, &kv_count)) {
        std::fclose(f);
        out->error = "invalid GGUF header: " + shard_path;
        return false;
    }

    std::string key;
    for (uint64_t i = 0; i < kv_count; ++i) {
        uint32_t vtype = 0;
        if (!readString(f, &key) || !readPod(f, &vtype)) {
            std::fclose(f);
            out->error = "corrupt GGUF metadata: " + shard_path;
            return false;
        }
        if (key == "general.architecture" && vtype == 8) {
            if (!readString(f, &out->architecture)) {
                std::fclose(f);
                out->error = "corrupt general.architecture";
                return false;
            }
        } else if (endsWith(key, ".expert_count")) {
            uint64_t val = 0;
            if (!readUintMeta(f, vtype, &val)) {
                std::fclose(f);
                out->error = "corrupt expert_count";
                return false;
            }
            if (val > out->expert_count) {
                out->expert_count = static_cast<uint32_t>(val);
            }
        } else if (endsWith(key, ".expert_used_count")) {
            uint64_t val = 0;
            if (!readUintMeta(f, vtype, &val)) {
                std::fclose(f);
                out->error = "corrupt expert_used_count";
                return false;
            }
            if (val > out->expert_used_count) {
                out->expert_used_count = static_cast<uint32_t>(val);
            }
        } else {
            if (!skipMetadataValue(f, vtype)) {
                std::fclose(f);
                out->error = "unsupported GGUF metadata type";
                return false;
            }
        }
    }

    std::string tname;
    for (uint64_t i = 0; i < tensor_count; ++i) {
        uint32_t n_dims = 0;
        if (!readString(f, &tname) || !readPod(f, &n_dims) || n_dims == 0 || n_dims > kMaxDims) {
            std::fclose(f);
            out->error = "corrupt GGUF tensor entry";
            return false;
        }
        uint64_t ne[kMaxDims] = {};
        for (uint32_t d = 0; d < n_dims; ++d) {
            if (!readPod(f, &ne[d])) {
                std::fclose(f);
                out->error = "corrupt GGUF tensor dims";
                return false;
            }
        }
        uint32_t type_id = 0;
        uint64_t offset = 0;
        if (!readPod(f, &type_id) || !readPod(f, &offset)) {
            std::fclose(f);
            out->error = "corrupt GGUF tensor info";
            return false;
        }

        const uint64_t bytes = tensorByteSize(type_id, ne, n_dims);
        const TypeGeom geom = typeGeom(type_id);
        if (n_dims == 3 && (isExpertTensorName(tname) || out->expert_count > 1)) {
            if (isExpertTensorName(tname)) {
                ++out->expert_3d_tensors;
                out->expert_3d_bytes += bytes;
                if (ne[2] > out->expert_count) {
                    out->expert_count = static_cast<uint32_t>(ne[2]);
                }
                expert_types->insert(geom.name);
                if (geom.is_k_quant) {
                    out->has_k_quant_experts = true;
                }
                if (!geom.repack_3d_supported || bytes == 0 || (ne[1] % geom.row_align) != 0) {
                    *saw_any_3d_unsupported = true;
                }
            } else {
                // Unexpected 3D tensor inside an MoE model: disable expert cache for safety.
                *saw_any_3d_unsupported = true;
                out->non_expert_bytes += bytes;
            }
        } else {
            out->non_expert_bytes += bytes;
        }
    }

    std::fclose(f);
    return true;
}

}  // namespace

GgufModelSummary inspectGgufModel(const std::string& path) {
    GgufModelSummary out;
    if (path.empty()) {
        out.error = "empty path";
        return out;
    }

    const std::vector<std::string> shards = discoverSplitShards(path);
    out.shard_count = static_cast<uint32_t>(shards.size());
    std::set<std::string> expert_types;
    bool saw_any_3d_unsupported = false;

    for (const std::string& shard : shards) {
        out.total_file_bytes += fileSizeBytes(shard);
        if (!inspectOneShard(shard, &out, &expert_types, &saw_any_3d_unsupported)) {
            out.valid = false;
            return out;
        }
    }

    for (const std::string& name : expert_types) {
        if (!out.expert_types_summary.empty()) {
            out.expert_types_summary += '+';
        }
        out.expert_types_summary += name;
    }

    out.all_experts_repack_supported =
        out.expert_3d_tensors > 0 && !saw_any_3d_unsupported;
    out.valid = true;
    return out;
}
