/*
 * Native bounds tests for the vendored bc-slip39 restore path, built with
 * AddressSanitizer and UndefinedBehaviorSanitizer by tools/host-jni/native-test.sh
 * (run before the JVM unit tests). Any out-of-bounds access aborts the run.
 */

#include <stdint.h>
#include <stdio.h>
#include <string.h>

#include "bc-slip39.h"
#include "slip39-errors.h"

static int failures = 0;

#define CHECK(cond, ...) do { \
    if(!(cond)) { \
        fprintf(stderr, "FAIL %s:%d: ", __FILE__, __LINE__); \
        fprintf(stderr, __VA_ARGS__); \
        fprintf(stderr, "\n"); \
        failures++; \
    } \
} while(0)

static void fixed_rng(uint8_t *buf, size_t len, void *ctx) {
    (void)ctx;
    for(size_t i = 0; i < len; ++i) buf[i] = (uint8_t)(i * 17 + 3);
}

#define MAX_WORDS 40

/* Splits a 32-byte secret into groups_length groups of 1-of-1 members with
 * the given group threshold, then combines the first `use` shares. */
static void combine_extra_groups(uint8_t group_threshold, uint8_t groups_length, uint32_t use) {
    uint8_t secret[32];
    for(int i = 0; i < 32; ++i) secret[i] = (uint8_t)(i + 1);

    group_descriptor groups[16];
    for(int i = 0; i < groups_length; ++i) {
        groups[i].threshold = 1;
        groups[i].count = 1;
        groups[i].passwords = NULL;
    }

    uint16_t mnemonics[16 * MAX_WORDS];
    uint32_t mnemonic_length = 0;
    int generated = slip39_generate(group_threshold, groups, groups_length, secret, 32, "", 0,
                                    &mnemonic_length, mnemonics, 16 * MAX_WORDS, NULL, fixed_rng);
    CHECK(generated == groups_length, "generate %u-of-%u returned %d", group_threshold, groups_length, generated);
    if(generated != groups_length) return;

    const uint16_t *ptrs[16];
    for(uint32_t i = 0; i < use; ++i) ptrs[i] = mnemonics + i * mnemonic_length;

    uint8_t out[32];
    memset(out, 0, sizeof(out));
    int rv = slip39_combine(ptrs, mnemonic_length, use, "", NULL, out, sizeof(out));
    CHECK(rv == 32, "combine %u shares of %u-of-%u returned %d", use, group_threshold, groups_length, rv);
    CHECK(memcmp(out, secret, 32) == 0, "combine %u shares of %u-of-%u recovered the wrong secret",
          use, group_threshold, groups_length);
}

/* More shares than any valid set can hold must be refused before the share
 * array is read or sized on the stack. Only one pointer is valid here. */
static void combine_refuses_oversized_share_count(void) {
    uint16_t words[20] = {0};
    const uint16_t *ptrs[1] = { words };
    uint8_t out[32];
    int rv = slip39_combine(ptrs, 20, 1u << 22, "", NULL, out, sizeof(out));
    CHECK(rv == ERROR_INVALID_SHARD_SET, "oversized share count returned %d", rv);
}

/* Leaves non-zero bytes where the parser's word buffer will live. */
static void __attribute__((noinline)) dirty_stack(void) {
    volatile char junk[4096];
    for(size_t i = 0; i < sizeof(junk); ++i) junk[i] = 'z';
}

/* A 15-letter token fills the parser's word buffer exactly; the buffer must
 * still be terminated, whatever the stack held before. */
static void parse_fifteen_letter_token(void) {
    uint16_t words[4];
    dirty_stack();
    uint32_t n = slip39_words_for_strings("academic abcdefghijklmno", words, 4);
    CHECK(n == (uint32_t)-1, "15-letter token parsed as %u words", n);
}

int main(void) {
    /* The app's own 1-of-N scheme: N singleton groups, group threshold 1. */
    for(uint32_t use = 1; use <= 4; ++use) combine_extra_groups(1, 4, use);
    /* Group threshold 2 of 16 groups, every group supplied. */
    combine_extra_groups(2, 16, 16);
    combine_extra_groups(16, 16, 16);
    combine_refuses_oversized_share_count();
    parse_fifteen_letter_token();

    if(failures) {
        fprintf(stderr, "%d native check(s) failed\n", failures);
        return 1;
    }
    printf("native bounds tests passed\n");
    return 0;
}
