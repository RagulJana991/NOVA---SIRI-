// Compile-only check. This proves ISA eligibility, not which kernel ran.
#if !defined(__aarch64__)
#error "Nova fixture comparisons currently require arm64-v8a"
#endif
#if NOVA_CHECK_FP16 != defined(__ARM_FEATURE_FP16_VECTOR_ARITHMETIC)
#error "GGML FP16 vector flag differs from requested Nova variant"
#endif
#if NOVA_CHECK_DOTPROD != defined(__ARM_FEATURE_DOTPROD)
#error "GGML dot product flag differs from requested Nova variant"
#endif
#if NOVA_CHECK_I8MM != defined(__ARM_FEATURE_MATMUL_INT8)
#error "GGML I8MM flag differs from requested Nova variant"
#endif
