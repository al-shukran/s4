/*
 * Native tests for the vendored bc-slip39, bc-shamir and bc-crypto-base code,
 * built with AddressSanitizer and UndefinedBehaviorSanitizer by
 * tools/host-jni/native-test.sh (run before the JVM unit tests). Any
 * out-of-bounds access or undefined behaviour aborts the run.
 *
 * Usage: slip39_bounds_test [test-name]  (no argument runs every test)
 */

#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

#include "bc-slip39.h"
#include "encrypt.h"
#include "rs1024.h"
#include "slip39-errors.h"
#include <bc-crypto-base/bc-crypto-base.h>
#include <bc-shamir/shamir-constants.h>
#include <bc-shamir/shamir.h>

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

/* Not in the public headers. */
int decode_mnemonic(const uint16_t *mnemonic, uint32_t mnemonic_length, slip39_shard *shard);

/* Not in the public headers. */
int encode_mnemonic(const slip39_shard *shard, uint16_t *destination, uint32_t destination_length);

/* The iteration exponent is a 4-bit field (issues #16, #33): the bit above it
 * is the extendable backup flag (issue #37), so no share can carry an exponent
 * of 16 or more. Setting that bit without the matching checksum is refused. */
static void combine_refuses_large_iteration_exponent(void) {
    uint8_t secret[16];
    for(int i = 0; i < 16; ++i) secret[i] = (uint8_t)(i + 1);
    group_descriptor group = { 1, 1, NULL };
    uint16_t words[MAX_WORDS];
    uint32_t length = 0;
    int generated = slip39_generate(1, &group, 1, secret, sizeof(secret), "", 0,
                                    &length, words, MAX_WORDS, NULL, fixed_rng);
    CHECK(generated == 1, "generate 1-of-1 returned %d", generated);
    if(generated != 1) return;

    const uint8_t exponents[] = { 16, 20, 31 };
    for(size_t e = 0; e < sizeof(exponents); ++e) {
        uint16_t share[MAX_WORDS];
        memcpy(share, words, length * sizeof(uint16_t));
        share[1] = (uint16_t)((share[1] & ~31u) | exponents[e]);
        rs1024_create_checksum(share, length, 0);
        const uint16_t *ptrs[1] = { share };
        uint8_t out[32];
        int rv = slip39_combine(ptrs, length, 1, "", NULL, out, sizeof(out));
        CHECK(rv == ERROR_INVALID_MNEMONIC_CHECKSUM, "exponent bits %u returned %d", exponents[e], rv);
    }

    /* A small supported exponent (1, the Trezor default) still restores. */
    uint16_t share[MAX_WORDS];
    memcpy(share, words, length * sizeof(uint16_t));
    share[1] = (uint16_t)((share[1] & ~31u) | 1u);
    rs1024_create_checksum(share, length, 0);
    const uint16_t *ptrs[1] = { share };
    uint8_t out[32];
    int rv = slip39_combine(ptrs, length, 1, "", NULL, out, sizeof(out));
    CHECK(rv == 16, "exponent 1 returned %d", rv);

    int refused = slip39_generate(1, &group, 1, secret, sizeof(secret), "", 16,
                                  &length, words, MAX_WORDS, NULL, fixed_rng);
    CHECK(refused == ERROR_INVALID_ITERATION_EXPONENT, "generate at exponent 16 returned %d", refused);

    /* The largest exponent of the format is accepted. Decoding only: the
     * full key stretching takes minutes under the sanitizers. */
    memcpy(share, words, generated * length * sizeof(uint16_t));
    share[1] = (uint16_t)((share[1] & ~31u) | 15u);
    rs1024_create_checksum(share, length, 0);
    slip39_shard shard;
    rv = decode_mnemonic(share, length, &shard);
    CHECK(rv == 16, "exponent 15 decode returned %d", rv);

    /* An exponent above 10 round-trips to the same secret. */
    generated = slip39_generate(1, &group, 1, secret, sizeof(secret), "", 11,
                                &length, words, MAX_WORDS, NULL, fixed_rng);
    CHECK(generated == 1, "generate at exponent 11 returned %d", generated);
    if(generated != 1) return;
    ptrs[0] = words;
    rv = slip39_combine(ptrs, length, 1, "", NULL, out, sizeof(out));
    CHECK(rv == 16 && memcmp(out, secret, 16) == 0, "exponent 11 round trip returned %d", rv);
}

/* Extendable shares (issue #37): bit 4 of the second word is the extendable
 * backup flag. It selects the "shamir_extendable" checksum and an empty salt
 * prefix for decryption, and a set must not mix flagged and classic shares.
 * Agreement with the reference implementation is checked by the official
 * vectors in Slip39Test. */
static void extendable_shares(void) {
    uint8_t secret[16];
    for(int i = 0; i < 16; ++i) secret[i] = (uint8_t)(i + 1);
    group_descriptor group = { 2, 3, NULL };
    uint16_t classic[3 * MAX_WORDS];
    uint32_t length = 0;
    int generated = slip39_generate(1, &group, 1, secret, sizeof(secret), "", 0,
                                    &length, classic, 3 * MAX_WORDS, NULL, fixed_rng);
    CHECK(generated == 3, "generate 2-of-3 returned %d", generated);
    if(generated != 3) return;

    slip39_shard shard;
    shard.value_length = 32;
    CHECK(decode_mnemonic(classic, length, &shard) == 16 && shard.extendable == 0,
          "S4 must keep writing classic shares");
    const uint16_t identifier = shard.identifier;

    /* The same shares with the flag set and the extendable checksum. */
    uint16_t flagged[3 * MAX_WORDS];
    memcpy(flagged, classic, sizeof(flagged));
    for(int i = 0; i < 3; ++i) {
        uint16_t *share = flagged + i * length;
        share[1] |= 16u;
        rs1024_create_checksum(share, length, 1);
    }
    int rv = decode_mnemonic(flagged, length, &shard);
    CHECK(rv == 16 && shard.extendable == 1 && shard.iteration_exponent == 0 &&
          shard.identifier == identifier, "flagged share decoded as %d, ext %u, exp %u",
          rv, shard.extendable, shard.iteration_exponent);

    /* Encoding the decoded share gives the same words back. */
    uint16_t encoded[MAX_WORDS];
    CHECK(encode_mnemonic(&shard, encoded, MAX_WORDS) == (int)length &&
          memcmp(encoded, flagged, length * sizeof(uint16_t)) == 0,
          "flagged share does not encode to the same words");

    /* Each flag value accepts only its own checksum. */
    uint16_t wrong[MAX_WORDS];
    memcpy(wrong, flagged, length * sizeof(uint16_t));
    rs1024_create_checksum(wrong, length, 0);
    CHECK(decode_mnemonic(wrong, length, &shard) == ERROR_INVALID_MNEMONIC_CHECKSUM,
          "flagged share with the classic checksum accepted");
    memcpy(wrong, classic, length * sizeof(uint16_t));
    rs1024_create_checksum(wrong, length, 1);
    CHECK(decode_mnemonic(wrong, length, &shard) == ERROR_INVALID_MNEMONIC_CHECKSUM,
          "classic share with the extendable checksum accepted");

    /* The flagged set decrypts the same encrypted secret with no salt prefix. */
    uint8_t encrypted[16], expected[16], out[32];
    slip39_encrypt(secret, 16, "", 0, identifier, 0, encrypted);
    slip39_decrypt(encrypted, 16, "", 0, identifier, 1, expected);
    const uint16_t *pair[2] = { flagged, flagged + 2 * length };
    rv = slip39_combine(pair, length, 2, "", NULL, out, sizeof(out));
    CHECK(rv == 16 && memcmp(out, expected, 16) == 0 && memcmp(out, secret, 16) != 0,
          "flagged set combine returned %d or the wrong secret", rv);

    /* A set mixing flagged and classic shares is refused. */
    const uint16_t *mixed[2] = { classic, flagged + length };
    rv = slip39_combine(mixed, length, 2, "", NULL, out, sizeof(out));
    CHECK(rv == ERROR_INVALID_SHARD_SET, "mixed set returned %d", rv);
}

/* Shares of two secrets made with the same fixed randomness share the
 * identifier, so they can be mixed into one set that passes every metadata
 * check: 3 groups, group threshold 2, each group 2-of-3 members. */
#define SET_SHARES 9
static uint32_t make_set(uint8_t seed, uint16_t *mnemonics) {
    uint8_t secret[32];
    for(int i = 0; i < 32; ++i) secret[i] = (uint8_t)(seed + i);
    group_descriptor groups[3];
    for(int i = 0; i < 3; ++i) {
        groups[i].threshold = 2;
        groups[i].count = 3;
        groups[i].passwords = NULL;
    }
    uint32_t length = 0;
    int generated = slip39_generate(2, groups, 3, secret, 32, "", 0, &length, mnemonics,
                                    SET_SHARES * MAX_WORDS, NULL, fixed_rng);
    CHECK(generated == SET_SHARES, "generate 2-of-3 groups returned %d", generated);
    return generated == SET_SHARES ? length : 0;
}

/* group g, member m of a set made by make_set */
#define SHARE(set, g, m) ((set) + ((g) * 3 + (m)) * length)

static void combine_case(const char *name, const uint16_t **ptrs, uint32_t count, uint32_t length,
                         int expect_ok) {
    uint8_t out[32];
    int rv = slip39_combine(ptrs, length, count, "", NULL, out, sizeof(out));
    if(expect_ok) {
        CHECK(rv == 32, "%s: combine returned %d", name, rv);
    } else {
        CHECK(rv == SHAMIR_ERROR_CHECKSUM_FAILURE, "%s: combine returned %d", name, rv);
    }
}

/* Every share supplied must be checked, not only the first threshold groups
 * and members (issue #34). */
static void combine_checks_every_share(void) {
    static uint16_t a[SET_SHARES * MAX_WORDS], b[SET_SHARES * MAX_WORDS];
    uint32_t length = make_set(1, a);
    if(!length || make_set(101, b) != length) return;

    /* All nine shares of one set agree. */
    const uint16_t *all[SET_SHARES];
    for(int i = 0; i < SET_SHARES; ++i) all[i] = a + i * length;
    combine_case("full set", all, SET_SHARES, length, 1);

    /* Extra group whose members disagree, so its digest is wrong: last, then first. */
    const uint16_t *bad_last[6] = { SHARE(a,0,0), SHARE(a,0,1), SHARE(a,1,0), SHARE(a,1,1),
                                    SHARE(a,2,0), SHARE(b,2,1) };
    combine_case("bad-digest group last", bad_last, 6, length, 0);
    const uint16_t *bad_first[6] = { SHARE(a,2,0), SHARE(b,2,1), SHARE(a,0,0), SHARE(a,0,1),
                                     SHARE(a,1,0), SHARE(a,1,1) };
    combine_case("bad-digest group first", bad_first, 6, length, 0);

    /* Extra group with a valid digest that is off the group polynomial. */
    const uint16_t *foreign_group[6] = { SHARE(a,0,0), SHARE(a,0,1), SHARE(a,1,0), SHARE(a,1,1),
                                         SHARE(b,2,0), SHARE(b,2,1) };
    combine_case("foreign extra group", foreign_group, 6, length, 0);

    /* Extra member beyond the member threshold that is off the member polynomial. */
    const uint16_t *foreign_member[5] = { SHARE(a,0,0), SHARE(a,0,1), SHARE(b,0,2),
                                          SHARE(a,1,0), SHARE(a,1,1) };
    combine_case("foreign extra member", foreign_member, 5, length, 0);
}

/* hmac_sha256 and both PBKDF2 variants must give the same result when called
 * from several threads at once (issue #17). The long key takes the hashed-key
 * path of the HMAC setup. */
#define HMAC_ROUNDS 20000
typedef struct { uint8_t id; int wrong; uint8_t expected[32 + 32 + 64 + 64]; } thread_job;

#define KDF_BYTES (32 + 32 + 64 + 64)
static void kdf_outputs(uint8_t id, uint8_t out[KDF_BYTES]) {
    uint8_t key[200], msg[40];
    memset(key, id, sizeof(key));
    memset(msg, (uint8_t)(id ^ 0x5a), sizeof(msg));
    hmac_sha256(key, 16 + id, msg, sizeof(msg), out);
    pbkdf2_hmac_sha256(key, 150, msg, sizeof(msg), 2, out + 32, 32);
    pbkdf2_hmac_sha512(key, 150, msg, sizeof(msg), 2, out + 64, 64);
    hmac_sha512(key, 150, msg, sizeof(msg), out + 128);
}

static void *kdf_worker(void *arg) {
    thread_job *job = arg;
    uint8_t got[KDF_BYTES];
    for(int i = 0; i < HMAC_ROUNDS; ++i) {
        kdf_outputs(job->id, got);
        if(memcmp(job->expected, got, sizeof(got)) != 0) job->wrong++;
    }
    return NULL;
}

static void hmac_is_thread_safe(void) {
    thread_job jobs[2] = { { .id = 1 }, { .id = 2 } };
    pthread_t threads[2];
    /* Expected values are computed before any second thread exists. */
    for(int i = 0; i < 2; ++i) kdf_outputs(jobs[i].id, jobs[i].expected);
    for(int i = 0; i < 2; ++i) pthread_create(&threads[i], NULL, kdf_worker, &jobs[i]);
    for(int i = 0; i < 2; ++i) pthread_join(threads[i], NULL);
    for(int i = 0; i < 2; ++i) {
        CHECK(jobs[i].wrong == 0, "thread %d: %d of %d HMAC/PBKDF2 results wrong",
              i, jobs[i].wrong, HMAC_ROUNDS);
    }
}

/* Derived key bytes must not stay in stack frames after a call returns (issue
 * #19). The stack is cleared, the call is made, and the region its frames used
 * is searched for the result. */
#define STACK_WINDOW 32768
#define UNCHECKED __attribute__((noinline, no_sanitize("address", "undefined")))

static UNCHECKED void clear_stack(void) {
    volatile uint8_t window[STACK_WINDOW];
    for(size_t i = 0; i < STACK_WINDOW; ++i) window[i] = 0;
}

static UNCHECKED int stack_holds(const uint8_t *needle, size_t n) {
    volatile uint8_t window[STACK_WINDOW]; /* deliberately not initialized */
    for(size_t i = 0; i + n <= STACK_WINDOW; ++i) {
        size_t j = 0;
        while(j < n && window[i + j] == needle[j]) ++j;
        if(j == n) return 1;
    }
    return 0;
}

static uint8_t derived[64];
static uint8_t shares_out[3 * 32];
static const uint8_t wipe_secret[32] = { 7, 1, 8, 2, 8, 1, 8, 2, 8, 4, 5, 9 };

static __attribute__((noinline)) void run_pbkdf2_sha256(void) {
    pbkdf2_hmac_sha256(wipe_secret, 32, wipe_secret, 8, 2, derived, 32);
}
static __attribute__((noinline)) void run_pbkdf2_sha512(void) {
    pbkdf2_hmac_sha512(wipe_secret, 32, wipe_secret, 8, 2, derived, 64);
}
static __attribute__((noinline)) void run_split(void) {
    split_secret(2, 3, wipe_secret, 32, shares_out, NULL, fixed_rng);
}

/* slip39_encrypt must not leave the passphrase-derived round input or the last
 * Feistel round output on the stack (issue #19). Extendable shares use no salt,
 * so the rounds can be recomputed here with round_function. */
static const char enc_passphrase[] = "wipe probe 7";
static const uint8_t enc_input[32] = {
    9, 3, 1, 4, 1, 5, 9, 2, 6, 5, 3, 5, 8, 9, 7, 9,
    3, 2, 3, 8, 4, 6, 2, 6, 4, 3, 3, 8, 3, 2, 7, 9,
};
static const uint8_t no_salt[1] = { 0 };
static uint8_t enc_output[32], enc_expected[32], enc_last_f[16];
/* The last round's pass buffer: its round index, then the passphrase and NUL.
 * sprintf can leave a copy of the bare passphrase on the stack, so the index
 * byte is part of the needle. */
static uint8_t enc_round_input[sizeof(enc_passphrase) + 1];

static __attribute__((noinline)) void run_encrypt(void) {
    slip39_encrypt(enc_input, 32, enc_passphrase, 0, 0, 1, enc_output);
}

static void recompute_encrypt(void) {
    uint8_t *l, *r, *t;
    memcpy(enc_expected, enc_input + 16, 16);
    memcpy(enc_expected + 16, enc_input, 16);
    r = enc_expected;
    l = enc_expected + 16;
    for(uint8_t i = 0; i < ROUND_COUNT; ++i) {
        round_function(i, enc_passphrase, 0, no_salt, 0, r, 16, enc_last_f, 16);
        t = l;
        l = r;
        r = t;
        for(uint32_t j = 0; j < 16; ++j) r[j] ^= enc_last_f[j];
    }
}

static void kdf_leaves_no_stack_copy(void) {
    clear_stack();
    run_pbkdf2_sha256();
    CHECK(!stack_holds(derived, 32), "PBKDF2-SHA256 output left on the stack");

    clear_stack();
    run_pbkdf2_sha512();
    CHECK(!stack_holds(derived, 64), "PBKDF2-SHA512 output left on the stack");

    /* The split digest is HMAC-SHA256(random part, secret); only its first 4
     * bytes belong in a share. */
    static uint8_t random_part[28], digest[32];
    fixed_rng(random_part, sizeof(random_part), NULL);
    hmac_sha256(random_part, sizeof(random_part), wipe_secret, 32, digest);
    clear_stack();
    run_split();
    CHECK(!stack_holds(digest + 4, 28), "split digest left on the stack");

    recompute_encrypt();
    clear_stack();
    run_encrypt();
    CHECK(memcmp(enc_output, enc_expected, sizeof(enc_output)) == 0,
          "slip39_encrypt disagrees with the round-by-round recomputation");
    enc_round_input[0] = ROUND_COUNT - 1;
    memcpy(enc_round_input + 1, enc_passphrase, sizeof(enc_passphrase));
    CHECK(!stack_holds(enc_round_input, sizeof(enc_round_input)),
          "passphrase round input left on the stack");
    CHECK(!stack_holds(enc_last_f, sizeof(enc_last_f)), "last Feistel round output left on the stack");
}

typedef struct { const char *name; void (*run)(void); } named_test;

static void app_scheme_extra_groups(void) {
    /* The app's own 1-of-N scheme: N singleton groups, group threshold 1. */
    for(uint32_t use = 1; use <= 4; ++use) combine_extra_groups(1, 4, use);
    /* Group threshold 2 of 16 groups, every group supplied. */
    combine_extra_groups(2, 16, 16);
    combine_extra_groups(16, 16, 16);
}

static const named_test tests[] = {
    { "extra-groups", app_scheme_extra_groups },
    { "oversized-share-count", combine_refuses_oversized_share_count },
    { "fifteen-letter-token", parse_fifteen_letter_token },
    { "iteration-exponent", combine_refuses_large_iteration_exponent },
    { "extendable", extendable_shares },
    { "every-share-checked", combine_checks_every_share },
    { "hmac-threads", hmac_is_thread_safe },
    { "stack-wipes", kdf_leaves_no_stack_copy },
};

int main(int argc, char **argv) {
    int ran = 0;
    for(size_t i = 0; i < sizeof(tests) / sizeof(tests[0]); ++i) {
        if(argc > 1 && strcmp(argv[1], tests[i].name) != 0) continue;
        tests[i].run();
        ran++;
    }
    CHECK(ran > 0, "no test named %s", argc > 1 ? argv[1] : "");

    if(failures) {
        fprintf(stderr, "%d native check(s) failed\n", failures);
        return 1;
    }
    printf("native bounds tests passed\n");
    return 0;
}
