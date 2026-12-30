/* Apache-2.0. Inert synthetic ABI stub for trace writer tests only.
 * Never package/link this into an actual runtime reference. */
#include "tinyasr.h"
#include <assert.h>
#include <string.h>
struct tinyasr_models { int valid; };
struct tinyasr_file { size_t frames; int ready; };
struct tinyasr_session { size_t frames; };
static struct tinyasr_models model;
static struct tinyasr_file file;
static struct tinyasr_session session;
/* Exact byte preservation test: Unicode, quote and escaped newline. */
static const char words[]="[{\r\n\"text\":\"測試 \\\"x\\\"\\n\",\"start\":0,\"end\":0.1}]";
uint32_t tinyasr_version(void){return 10;}
tinyasr_models *tinyasr_load_file(const char *a,const char *b,char *e,size_t n){
    (void)a;(void)b;(void)e;(void)n;model.valid=1;return &model;
}
void tinyasr_set_threads(tinyasr_models *m,uint32_t n){assert(m==&model && n==1);}
int tinyasr_set_para_file(tinyasr_models *m,const char *p,char *e,size_t n){
    assert(m==&model);(void)p;(void)e;(void)n;return 1;
}
void tinyasr_free(tinyasr_models *m){assert(m==&model);model.valid=0;}
tinyasr_file *tinyasr_file_new(const tinyasr_models *m,const char *l,uint32_t beam,char *e,size_t n){
    assert(m==&model && !strcmp(l,"en") && beam==0);(void)e;(void)n;file=(struct tinyasr_file){0};return &file;
}
const char *tinyasr_file_lang(const tinyasr_file *f){assert(f==&file);return "en";}
void tinyasr_file_push(tinyasr_file *f,const float *p,size_t n){
    assert(f==&file && p && (n==1600 || n==1));f->frames+=n;if(f->frames==1601)f->ready=1;
}
void tinyasr_file_finish(tinyasr_file *f){assert(f==&file && f->frames==1601);}
const char *tinyasr_file_next(tinyasr_file *f){
    assert(f==&file);if(f->ready){f->ready=0;return words;}return NULL;
}
void tinyasr_file_free(tinyasr_file *f){assert(f==&file);}
tinyasr_session *tinyasr_session_new(const tinyasr_models *m,const char *l,double (*clock)(void),
                                    uint32_t beam,int low,char *e,size_t n){
    assert(m==&model && !strcmp(l,"en") && clock && beam==0 && low==0);
    (void)e;(void)n;session=(struct tinyasr_session){0};return &session;
}
const char *tinyasr_session_lang(const tinyasr_session *s){assert(s==&session);return "en";}
const char *tinyasr_session_push(tinyasr_session *s,const float *p,size_t n){
    assert(s==&session && p && (n==1600 || n==1));s->frames+=n;return "[]";
}
const char *tinyasr_session_finish(tinyasr_session *s){
    assert(s==&session && s->frames==1601);
    return "[{\"type\":\"commit\",\"words\":[{\"text\":\"測試 \\\"x\\\"\\n\",\"start\":0,\"end\":0.1}]}]";
}
void tinyasr_session_free(tinyasr_session *s){assert(s==&session);}
