#include "tinyasr.h"
#include "tinylid.h"
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <sys/resource.h>
#include <time.h>
#define CHECK(x) do { if (!(x)) { fprintf(stderr,"failure: %s\n",#x); exit(1); } } while(0)
static double now(void){ struct timespec t; CHECK(clock_gettime(CLOCK_MONOTONIC,&t)==0); return t.tv_sec+t.tv_nsec/1e9; }
static void *read_bytes(const char *path,size_t *n){
 FILE *f=fopen(path,"rb"); CHECK(f); CHECK(fseek(f,0,SEEK_END)==0); long len=ftell(f); CHECK(len>0); rewind(f);
 void *b=malloc((size_t)len); CHECK(b); CHECK(fread(b,1,(size_t)len,f)==(size_t)len); CHECK(!fclose(f)); *n=(size_t)len; return b;
}
static void metric(const char *name,int round,double sec){printf("{\"kind\":\"metric\",\"name\":\"%s\",\"round\":%d,\"seconds\":%.9f}\n",name,round,sec);}
static void event(const char *phase,int round,size_t frame,const char *json){ CHECK(json); printf("{\"kind\":\"%s\",\"round\":%d,\"frame\":%zu,\"data\":%s}\n",phase,round,frame,json); }
static void drain(tinyasr_file *f,int round,size_t frame,const char *phase){const char *s; while((s=tinyasr_file_next(f))) event(phase,round,frame,s);}
int main(int argc,char **argv){
 CHECK(argc==7); char err[512]={0}; size_t bytes,lbytes,vbytes; float *pcm=read_bytes(argv[5],&bytes); CHECK(bytes%4==0); size_t n=bytes/4;
 double t=now(); tinyasr_models *m=tinyasr_load_file(argv[1],argv[2],err,sizeof err); if(!m) fprintf(stderr,"%s\n",err); CHECK(m);
 CHECK(tinyasr_version()==10); printf("{\"kind\":\"abi\",\"version\":%u,\"chunk_ms\":%u}\n",tinyasr_version(),tinyasr_chunk_ms(m)); metric("load",0,now()-t);
 CHECK(tinyasr_session_new(m,"en,zh",NULL,0,0,err,sizeof err)==NULL); CHECK(tinyasr_file_new(m,"",0,err,sizeof err)==NULL);
 tinyasr_set_threads(m,1);
 uint8_t *lidbytes=read_bytes(argv[3],&lbytes),*vad=read_bytes(argv[2],&vbytes);
 t=now(); TinylidModel *lid=tinylid_load(lidbytes,lbytes); CHECK(lid); free(lidbytes); CHECK(tinylid_set_vad(lid,vad,vbytes)==0); free(vad); metric("lid_load",0,now()-t);
 for(int r=0;r<3;r++){
  char language[32]={0}; float p=0; t=now(); int rc=tinylid_detect(lid,pcm,n,"en,zh-Hans,yue",language,sizeof language,&p); CHECK(rc==0||rc==1); metric("lid",r,now()-t);
  printf("{\"kind\":\"lid\",\"round\":%d,\"rc\":%d,\"language\":\"%s\",\"confidence\":%.9g}\n",r,rc,language,p);
  if(r==2){CHECK(tinyasr_set_para_file(m,argv[4],err,sizeof err)==1);}
  t=now(); tinyasr_file *f=tinyasr_file_new(m,argv[6],0,err,sizeof err); CHECK(f); CHECK(!strcmp(tinyasr_file_lang(f),argv[6]));
  for(size_t i=0;i<n;){size_t k=n-i<1600?n-i:1600; tinyasr_file_push(f,pcm+i,k); i+=k; drain(f,r,i,"file_next");}
  tinyasr_file_finish(f); drain(f,r,n,"file_finish"); CHECK(tinyasr_file_next(f)==NULL); tinyasr_file_free(f); metric("file",r,now()-t);
  t=now(); tinyasr_session *s=tinyasr_session_new(m,argv[6],now,0,0,err,sizeof err); CHECK(s); CHECK(!strcmp(tinyasr_session_lang(s),argv[6]));
  for(size_t i=0;i<n;){size_t k=n-i<1600?n-i:1600; event("session_push",r,i+k,tinyasr_session_push(s,pcm+i,k)); i+=k;}
  event("session_finish",r,n,tinyasr_session_finish(s)); tinyasr_session_free(s); metric("session",r,now()-t);
 }
 tinylid_free(lid); tinyasr_free(m); free(pcm); struct rusage u; CHECK(!getrusage(RUSAGE_SELF,&u)); printf("{\"kind\":\"rss\",\"peak_bytes\":%ld}\n",u.ru_maxrss);
 return 0;
}
