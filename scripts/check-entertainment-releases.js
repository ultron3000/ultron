#!/usr/bin/env node
"use strict";
const fs=require("node:fs");
const path=require("node:path");
const root=path.resolve(__dirname,"..");
const file=path.join(root,"cloudtv-app-catalogue.json");
const feeds=[
 ["Netflix","Netflix new series movie release"],
 ["Paramount+","Paramount Plus new series movie release"],
 ["Apple TV+","Apple TV Plus new series movie release"],
 ["BBC","BBC new series movie release"],
 ["Disney+","Disney Plus new series movie release"],
 ["Pixar","Pixar upcoming movie release"],
 ["DreamWorks","DreamWorks Animation new movie release"],
 ["Sony Pictures Animation","Sony Pictures Animation new movie release"]
];
const normalize=s=>String(s||"").normalize("NFKD").toLowerCase().replace(/[^a-z0-9]+/g," ").trim();
function decode(s){return String(s||"").replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g,"$1").replace(/&amp;/g,"&").replace(/&quot;/g,'"').replace(/&#39;/g,"'").replace(/&lt;/g,"<").replace(/&gt;/g,">").replace(/<[^>]+>/g,"").trim();}
async function main(){
 const catalog=JSON.parse(fs.readFileSync(file,"utf8"));
 const titles=[...(catalog.movies||[]),...(catalog.series||[])].filter(x=>x&&x.title);
 const signals=[];
 for(const [brand,query] of feeds){
  const url="https://news.google.com/rss/search?q="+encodeURIComponent(query)+"&hl=en-IN&gl=IN&ceid=IN:en";
  try{
   const response=await fetch(url,{headers:{"user-agent":"CloudTVCatalogueBot/1.0"}});
   if(!response.ok)throw new Error("HTTP "+response.status);
   const xml=await response.text();
   for(const item of xml.matchAll(/<item>([\s\S]*?)<\/item>/g)){
    const body=item[1],title=decode((body.match(/<title>([\s\S]*?)<\/title>/)||[])[1]);
    const link=decode((body.match(/<link>([\s\S]*?)<\/link>/)||[])[1]);
    const pubDate=decode((body.match(/<pubDate>([\s\S]*?)<\/pubDate>/)||[])[1]);
    if(!title)continue;
    const headline=normalize(title);
    for(const media of titles){
     const key=normalize(media.title);
     if(key.length<8||!headline.includes(key))continue;
     const date=Date.parse(pubDate);
     if(Number.isFinite(date)&&Date.now()-date>14*86400000)continue;
     signals.push({title:media.title,brand,headline:title,source:link,publishedAt:Number.isFinite(date)?new Date(date).toISOString():""});
    }
   }
  }catch(error){console.warn("Release feed unavailable:",brand,error.message);}
 }
 const unique=new Map();
 for(const s of signals){const k=normalize(s.title);if(!unique.has(k))unique.set(k,s);}
 const payload={checkedAt:new Date().toISOString(),source:"Google News RSS",matchPolicy:"Only exact existing repository catalogue titles are promoted; no external titles or playback URLs are imported.",matches:[...unique.values()]};
 fs.writeFileSync(path.join(root,"release-signals.json"),JSON.stringify(payload,null,2)+"\n");
 console.log(JSON.stringify({feeds:feeds.length,matchedTitles:payload.matches.length,checkedAt:payload.checkedAt}));
}
main().catch(e=>{console.error(e);process.exit(1);});
