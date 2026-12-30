/* Apache-2.0. Future same-device direct C diagnostic, full FILE/LIVE
 * schedule. No file/driver/device access except explicit model/PCM paths.
 * Historical G1-01 reference remains byte-for-byte unchanged. */
#include "tinyasr.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <time.h>
#define CHECK(x) do{if(!(x)){fprintf(stderr,"full trace failure: %s\n",#x);exit(1);}}while(0)
static double now(void){struct timespec t;CHECK(clock_gettime(CLOCK_MONOTONIC,&t)==0);return t.tv_sec+t.tv_nsec/1e9;}
static float *read_pcm(const char *path,size_t *frames){
    FILE *f=fopen(path,"rb");CHECK(f);CHECK(fseek(f,0,SEEK_END)==0);
    long len=ftell(f);CHECK(len>0 && len<=64*1024*1024 && len%4==0);
    rewind(f);float *p=malloc((size_t)len);CHECK(p);CHECK(fread(p,1,(size_t)len,f)==(size_t)len);
    CHECK(fclose(f)==0);*frames=(size_t)len/4;return p;
}
static void json_string(const char *raw){
    if(!raw){fputs("null",stdout);return;}
    fputc('"',stdout);
    for(const unsigned char *p=(const unsigned char*)raw;*p;p++){
        if(*p=='"' || *p=='\\'){fputc('\\',stdout);fputc(*p,stdout);}
        else if(*p<0x20)printf("\\u%04x",(unsigned)*p);
        else fputc(*p,stdout);
    }
    fputc('"',stdout);
}
static void call(const char *fixture,const char *mode,size_t *index,const char *kind,
                 const char *phase,size_t start,size_t count,const char *raw){
    printf("{\"schema\":2,\"fixture\":");json_string(fixture);
    printf(",\"mode\":");json_string(mode);
    printf(",\"kind\":");json_string(kind);
    printf(",\"call\":%zu,\"phase\":",(*index)++);json_string(phase);
    printf(",\"frameStart\":%zu,\"frameCount\":%zu,\"frameEnd\":%zu,\"raw\":",start,count,start+count);
    json_string(raw);puts("}");
}
static void drain(tinyasr_file *file,const char *fixture,size_t *index,const char *phase,size_t end){
    for(unsigned i=0;i<4096;i++){
        const char *raw=tinyasr_file_next(file);
        call(fixture,"FILE",index,"next",phase,end,0,raw);
        if(!raw)return;
    }
    CHECK(0 && "FILE drain exceeded bound");
}
int main(int argc,char **argv){
    /* Model, VAD, LID path (retained CLI layout; LID separate probe),
     * TinyPar, PCM, language, fixture id. */
    CHECK(argc==8);char err[512]={0};size_t n;
    float *pcm=read_pcm(argv[5],&n);
    tinyasr_models *model=tinyasr_load_file(argv[1],argv[2],err,sizeof(err));CHECK(model);
    CHECK(tinyasr_version()==10);tinyasr_set_threads(model,1);
    CHECK(tinyasr_set_para_file(model,argv[4],err,sizeof(err))==1);
    const char *fixture=argv[7];size_t index=0;
    tinyasr_file *file=tinyasr_file_new(model,argv[6],0,err,sizeof(err));CHECK(file);
    CHECK(!strcmp(tinyasr_file_lang(file),argv[6]));
    for(size_t offset=0;offset<n;){
        size_t count=n-offset<1600?n-offset:1600;
        tinyasr_file_push(file,pcm+offset,count);
        call(fixture,"FILE",&index,"push","input",offset,count,NULL);
        offset+=count;drain(file,fixture,&index,"input",offset);
    }
    tinyasr_file_finish(file);call(fixture,"FILE",&index,"finish","finish",n,0,NULL);
    drain(file,fixture,&index,"finish",n);tinyasr_file_free(file);
    /* No extra post-drain probe: identical to raw JNI schedule. */
    index=0;
    tinyasr_session *session=tinyasr_session_new(model,argv[6],now,0,0,err,sizeof(err));CHECK(session);
    CHECK(!strcmp(tinyasr_session_lang(session),argv[6]));
    for(size_t offset=0;offset<n;){
        size_t count=n-offset<1600?n-offset:1600;
        const char *raw=tinyasr_session_push(session,pcm+offset,count);CHECK(raw);
        call(fixture,"LIVE",&index,"push","input",offset,count,raw);offset+=count;
    }
    const char *raw=tinyasr_session_finish(session);CHECK(raw);
    call(fixture,"LIVE",&index,"finish","finish",n,0,raw);
    tinyasr_session_free(session);tinyasr_free(model);free(pcm);return 0;
}
