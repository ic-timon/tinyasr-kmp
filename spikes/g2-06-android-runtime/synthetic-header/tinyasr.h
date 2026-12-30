/* Apache-2.0. Minimal test-only declarations for the inert v2 trace writer
 * stub. This is NOT the upstream header, ABI attestation or production
 * native build input. No model or real tinyasr implementation is linked. */
#ifndef TINYASR_INERT_TRACE_TEST_H
#define TINYASR_INERT_TRACE_TEST_H
#include <stddef.h>
#include <stdint.h>
typedef struct tinyasr_models tinyasr_models;
typedef struct tinyasr_file tinyasr_file;
typedef struct tinyasr_session tinyasr_session;
uint32_t tinyasr_version(void);
tinyasr_models *tinyasr_load_file(const char *,const char *,char *,size_t);
void tinyasr_set_threads(tinyasr_models *,uint32_t);
int tinyasr_set_para_file(tinyasr_models *,const char *,char *,size_t);
void tinyasr_free(tinyasr_models *);
tinyasr_file *tinyasr_file_new(const tinyasr_models *,const char *,uint32_t,char *,size_t);
const char *tinyasr_file_lang(const tinyasr_file *);
void tinyasr_file_push(tinyasr_file *,const float *,size_t);
void tinyasr_file_finish(tinyasr_file *);
const char *tinyasr_file_next(tinyasr_file *);
void tinyasr_file_free(tinyasr_file *);
tinyasr_session *tinyasr_session_new(const tinyasr_models *,const char *,double (*)(void),uint32_t,int,char *,size_t);
const char *tinyasr_session_lang(const tinyasr_session *);
const char *tinyasr_session_push(tinyasr_session *,const float *,size_t);
const char *tinyasr_session_finish(tinyasr_session *);
void tinyasr_session_free(tinyasr_session *);
#endif
