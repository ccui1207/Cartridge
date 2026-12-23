#pragma once

#include "llama.h"

extern "C" LLAMA_API llama_model * cartridge_load_paged_model(
        const char * path, llama_model_params params);
