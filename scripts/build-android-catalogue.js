#!/usr/bin/env node
"use strict";
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const root = path.resolve(__dirname, "..");
const read = p => fs.existsSync(path.join(root,p)) ? fs.readFileSync(path.join(root,p),"utf8") : "";
const slug = s => String(s||"").toLowerCase().replace(/\.html?$/i,"").replace(/[^a-z0-9]+/g,"-").replace(/^-|-$/g,"");
function extractArray(src, name) {
  const re = new RegExp("\\b(?:const|let|var)\\s+"+name+"\\s*=\\s*\\[","g");
  const m=re.exec(src); if(!m) return null;
  const start=src.indexOf("[",m.index); let depth=0,q="",esc=false,line=false,block=false;
  for(let i=start;i<src.length;i++){const c=src[i],n=src[i+1];
    if(line){if(c==="\n")line=false;continue;}
    if(block){if(c==="*"&&n==="/"){block=false;i++;}continue;}
    if(q){if(esc)esc=false;else if(c==="\\")esc=true;else if(c===q)q="";continue;}
    if(c==="/"&&n==="/"){line=true;i++;continue;} if(c==="/"&&n==="*"){block=true;i++;continue;}
    if(c==="'"||c==='"'||c==="\x60"){q=c;continue;}
    if(c==="[")depth++; else if(c==="]"&&--depth===0){
      try { const v=vm.runInNewContext("("+src.slice(start,i+1)+")",Object.create(null),{timeout:2000}); return Array.isArray(v)?v:null; } catch(e){
        // Some catalogue pages contain one malformed legacy object literal. Recover
        // valid top-level records individually instead of dropping the entire page.
        const rows=[];let objectStart=-1,braceDepth=0,quote="",escaped=false,lineComment=false,blockComment=false;
        for(let j=start+1;j<i;j++){const ch=src[j],next=src[j+1];
          if(lineComment){if(ch==="\\n")lineComment=false;continue;}
          if(blockComment){if(ch==="*"&&next==="/"){blockComment=false;j++;}continue;}
          if(quote){if(escaped)escaped=false;else if(ch==="\\\\")escaped=true;else if(ch===quote)quote="";continue;}
          if(ch==="/"&&next==="/"){lineComment=true;j++;continue;}if(ch==="/"&&next==="*"){blockComment=true;j++;continue;}
          if(ch==="'"||ch==='"'||ch==="\\x60"){quote=ch;continue;}
          if(ch==="{" ){if(braceDepth===0)objectStart=j;braceDepth++;}
          else if(ch==="}"&&braceDepth>0){braceDepth--;if(braceDepth===0&&objectStart>=0){
            try{const row=vm.runInNewContext("("+src.slice(objectStart,j+1)+")",Object.create(null),{timeout:500});if(row&&typeof row==="object"&&!Array.isArray(row))rows.push(row);}catch{}
            objectStart=-1;
          }}
        }
        if(rows.length)return rows;
        console.warn("Could not parse array "+name+": "+e.message);return null;
      }
    }
  } return null;
}
function htmlFiles(dir=root,out=[]){for(const e of fs.readdirSync(dir,{withFileTypes:true})){if(e.isDirectory()){if(![".git","node_modules","build","dist"].includes(e.name)&&!e.name.startsWith("."))htmlFiles(path.join(dir,e.name),out);}else if(/\.html?$/i.test(e.name))out.push(path.relative(root,path.join(dir,e.name)).replace(/\\/g,"/"));}return out;}
const moviesPage=read("movies.html"), seriesPage=read("series.html");
// The Marathi titles already exist in movies.html, but their dedicated page is the reliable language marker.
// Match movies.html exactly: its Marathi records omit category, and the website assigns "Marathi".
const movieRows=(extractArray(moviesPage,"movies")||[]).map(row=>{
  const category=String(row.category||"").trim()||"Marathi";
  return {...row,category};
});
const seriesRows=extractArray(seriesPage,"seriesData")||[];
const seriesPages=new Map();
for(const s of seriesRows){const u=String(s.url||s.href||s.page||"");const p=slug(u.split("?")[0].split("/").pop());if(p)seriesPages.set(p,s);}
const details={}; const animationRows=[];
for(const file of htmlFiles()){
  if(file==="movies.html"||file==="series.html")continue;
  const base=slug(path.basename(file));
  const src=read(file);
  const isSeries=seriesPages.has(base);
  if(isSeries){
    const candidates=["episodes","episodeData","episodeList","seasonData","seasons","movies","seriesData"];
    for(const name of candidates){const arr=extractArray(src,name);if(arr&&arr.length){details[base]={page:file,series:seriesPages.get(base),arrayName:name,items:arr.map(item=>{
        if(!item||typeof item!=="object"||Array.isArray(item))return item;
        const normalized={...item};
        if(normalized.episode==null)normalized.episode=normalized.episodeNumber??normalized.epNum??normalized.ep??null;
        if(normalized.season==null)normalized.season=normalized.seasonNumber??1;
        return normalized;
      })};break;}}
  } else if(/animation|pixar|dreamworks|disney|sony|illumination|anime/i.test(file)){
    const arr=extractArray(src,"movies")||extractArray(src,"animationMovies")||extractArray(src,"films");
    if(arr) for(const row of arr) if(row&&typeof row==="object") animationRows.push({...row,category:row.category||"Animation",_source:file});
  }
}
const seen=new Set();const movies=[];
for(const row of [...movieRows,...animationRows]){
  if(!row||typeof row!=="object")continue;
  const title=String(row.title||row.name||"").trim(); if(!title)continue;
  const k=title.toLowerCase(); if(seen.has(k))continue;seen.add(k);
  movies.push({...row,title,_source:row._source||"movies.html"});
}
const channels=JSON.parse(read("channels2.json")||"[]");
const seriesTrailerBlock=(seriesPage.match(/const\s+SERIES_HERO_TRAILERS\s*=\s*\{([\s\S]*?)\};/)||[])[1]||"";
const trailerMap={};
for(const m of seriesTrailerBlock.matchAll(/["']([^"']+)["']\s*:\s*["']([^"']+)["']/g)) trailerMap[m[1]]=m[2];
for(const [seriesSlug,detail] of Object.entries(details)){
  const detailHtml=read(detail.page||"");
  const match=detailHtml.match(/<iframe[^>]*id=["\'][^"\']*Trailer[^"\']*["\'][^>]*src=["\'][^"\']*youtube(?:-nocookie)?[.]com\/embed\/([A-Za-z0-9_-]{11})/i);
  if(match){const row=seriesRows.find(x=>slug(String(x.url||"").split("?")[0].split("/").pop())===seriesSlug);if(row&&!row.trailerId)row.trailerId=match[1];}
}
for(const row of seriesRows) if(trailerMap[row.title]) row.trailerId=trailerMap[row.title];
const decodeHtml=s=>String(s||"").replace(/&amp;/g,"&").replace(/&quot;/g,'"').replace(/&#39;/g,"'").replace(/&lt;/g,"<").replace(/&gt;/g,">");
const curatedHtml=read("curated-worlds.html");
const curatedWorlds=[];
for(const section of curatedHtml.matchAll(/<section class="world-section"[^>]*id="([^"]+)"[^>]*>([\s\S]*?)<\/section>/gi)){
  const sectionId=section[1], body=section[2];
  for(const card of body.matchAll(/<a class="world-card"[^>]*href="([^"]+)"[^>]*>([\s\S]*?)<\/a>/gi)){
    const inner=card[2], title=decodeHtml((inner.match(/<h3[^>]*>([\s\S]*?)<\/h3>/i)||[])[1]||"").replace(/<[^>]+>/g,"").trim();
    const image=decodeHtml((inner.match(/<img[^>]+src="([^"]+)"/i)||[])[1]||"");
    const desc=decodeHtml((inner.match(/<p[^>]*>([\s\S]*?)<\/p>/i)||[])[1]||"").replace(/<[^>]+>/g,"").trim();
    if(title){const url=decodeHtml(card[1]);curatedWorlds.push({id:slug(title),collectionKey:slug(url.split("?")[0].split("/").pop()),title,url,image,description:desc,category:sectionId});}
  }
}
const sequelRows=extractArray(read("sequels.html"),"sequelData")||[];
const sequels=sequelRows.filter(x=>x&&typeof x==="object"&&x.title).map(x=>{const url=x.href||x.url||"";return {...x,id:slug(x.title),collectionKey:slug(url.split("?")[0].split("/").pop()),title:String(x.title),image:x.img||x.image||"",url,description:x.desc||"",category:x.category||"sequel"};});

const studioFranchises=[];
const studioHtml=read("studios-franchise.html");
for(const card of studioHtml.matchAll(/<a\b([^>]*class=["'][^"']*\bcategory-card\b[^"']*["'][^>]*)>([\s\S]*?)<\/a>/gi)){
  const attrs=card[1],inner=card[2];
  const href=decodeHtml((attrs.match(/href=["']([^"']+)["']/i)||[])[1]||"");
  const title=decodeHtml((inner.match(/<h3[^>]*>([\s\S]*?)<\/h3>/i)||[])[1]||"").replace(/<[^>]+>/g,"").trim();
  const image=decodeHtml((inner.match(/<img[^>]+src=["']([^"']+)["']/i)||[])[1]||"");
  const description=decodeHtml((inner.match(/<span[^>]*>([\s\S]*?)<\/span>/i)||[])[1]||"").replace(/<[^>]+>/g,"").trim();
  if(title&&href){const collectionKey=slug(href.split("?")[0].split("/").pop());studioFranchises.push({id:collectionKey,collectionKey,title,url:href,image,description,category:"studio-franchise"});}
}
const collectionDetails={};
const htmlPathBySlug=new Map(htmlFiles().map(file=>[slug(path.basename(file)),file]));
const collectionArrayNames=["movies","tvShows","seriesData","godseVideos","animationMovies","films","franchiseMovies","movieData","videos","items","series"];
function readCollectionItems(page){
  const source=read(page);if(!source)return {arrayNames:[],items:[]};
  const items=[],arrayNames=[];
  for(const name of collectionArrayNames){
    const rows=extractArray(source,name);if(!rows||!rows.length)continue;
    arrayNames.push(name);
    for(const row of rows){
      if(!row||typeof row!=="object")continue;
      const title=String(row.title||row.name||row.label||"").trim();if(!title)continue;
      const hasDirectSource=!!(row.video||row.src||row.file||row.stream||row.playback);const itemType=(name==="seriesData"||name==="series")&&!hasDirectSource?"series":"movie";items.push({...row,title,category:row.category||(name==="tvShows"?"TV Series":undefined),_appType:itemType,_collectionArray:name});
    }
  }
  const seen=new Set();
  return {arrayNames,items:items.filter(row=>{const key=String(row.title).normalize("NFKD").toLowerCase().replace(/[^\p{L}\p{N}]+/gu," ").trim();if(!key||seen.has(key))return false;seen.add(key);return true;})};
}
for(const collection of [...curatedWorlds,...sequels,...studioFranchises]){
  const key=collection.collectionKey||slug(collection.url||collection.title);if(!key)continue;
  const page=htmlPathBySlug.get(key)||key+".html";if(!read(page))continue;
  const detail=readCollectionItems(page);
  collectionDetails[key]={page,arrayNames:detail.arrayNames,items:detail.items};
}

const studioNames=["NETFLIX","PARAMOUNT","APPLE","DISNEY","PIXAR","DREAMWORKS","BBC","HBO","MAX","MARVEL","DC","SONY","ILLUMINATION","UNIVERSAL","WARNER","PEACOCK","PRIME","MGM","AMC","HULU","STARZ"];
const collections=studioNames.map(name=>({id:slug(name),title:name==="BBC"?"BBC":name+" UNIVERSE",kind:"studio",items:seriesRows.filter(x=>String(x.badge||"").toUpperCase().includes(name)).map(x=>String(x.title||""))})).filter(x=>x.items.length);
let releaseWatch={checkedAt:"",source:"",matches:[]};
try{releaseWatch=JSON.parse(read("release-signals.json")||"{}");}catch{}
const releaseMap=new Map((releaseWatch.matches||[]).map(x=>[String(x.title||"").toLowerCase(),x]));
for(const row of [...movies,...seriesRows]){const signal=releaseMap.get(String(row.title||"").toLowerCase());if(signal)row._releaseSignal=signal;}
const payload={schemaVersion:3,generatedAt:new Date().toISOString(),releaseWatch:{checkedAt:releaseWatch.checkedAt||"",source:releaseWatch.source||"",matchedTitles:(releaseWatch.matches||[]).length},counts:{movies:movies.length,series:seriesRows.length,seriesDetailPages:Object.keys(details).length,channels:channels.length,animations:animationRows.length,curatedWorlds:curatedWorlds.length,sequels:sequels.length,studioFranchises:studioFranchises.length,collectionDetails:Object.keys(collectionDetails).length,collectionDetailsWithItems:Object.values(collectionDetails).filter(x=>x.items.length).length},movies,series:seriesRows,seriesDetails:details,channels,collections,curatedWorlds,sequels,studioFranchises,collectionDetails};
const out=path.join(root,"cloudtv-app-catalogue.json");fs.writeFileSync(out,JSON.stringify(payload));
console.log(JSON.stringify(payload.counts));
