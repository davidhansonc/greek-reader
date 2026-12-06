// The Lexicon panel's entry view (LexiconSheet.kt), ported from the Greek Bible app (build_reader.py, LOGEION_JS).
// Kotlin hands over one dictionary's entries from Logeion as HTML: Lex.show(entries, classical, scrollY).
// The HTML is someone else's, so only text and simple formatting are kept. Citations become links of the form
// greekreader://cite?w=tlg0059.tlg034&r=880e, which LexiconSheet.kt opens in this app's reader:
//  - classical citations in LSJ and Middle Liddell, through lsj_works.json (pipeline/lexicon/make_lsj_works.py)
//  - biblical references in every dictionary, to the NT (tlg0031) and Septuagint (tlg0527) in the library
(function(){
  var LW=window.LSJ_WORKS||{w:{},n:{}};
  function bare(s){return s.normalize("NFD").replace(/\p{M}/gu,"").toLowerCase().replace(/[.\s]/g,"")}

  // ---- the entry HTML: keep the text and simple formatting only ----
  var DROP={SCRIPT:1,STYLE:1,IFRAME:1,OBJECT:1,EMBED:1,LINK:1,META:1,FORM:1,INPUT:1,BUTTON:1,TEXTAREA:1,SELECT:1,IMG:1,SVG:1,VIDEO:1,AUDIO:1,BASE:1,TEMPLATE:1};
  function clean(html){
    var t=document.createElement("template"); t.innerHTML=html;
    [].slice.call(t.content.querySelectorAll("*")).forEach(function(el){
      if(DROP[el.tagName.toUpperCase()]){el.remove(); return}
      var osis=el.getAttribute("osisref"), st=el.getAttribute("style"), cl=el.getAttribute("class");
      [].slice.call(el.attributes).forEach(function(a){el.removeAttribute(a.name)});
      if(osis) el.setAttribute("data-osis",osis);
      if(st&&!/url\(|expression|position|@import|behavior/i.test(st)) el.setAttribute("style",st.replace(/font-size[^;]*;?/gi,""));
      if(cl) el.setAttribute("class",cl.split(/\s+/).filter(Boolean).map(function(c){return "lx-"+c.replace(/[^\w-]/g,"")}).join(" "));
    });
    return t.content;
  }

  // ---- biblical references ----
  // Abbott-Smith marks them (osisRef="John.13.35", "LXX:Sir.34.30"). The others write them out: LSJ "Ev.Jo. 1.1",
  // "1 Ep.Cor. 13.1", "LXX Ge. 1.2"; DGE "Eu.Io.3.22", "1Ep.Cor.13.13", "LXX 4Re.5.14"; Bailly "NT. Matth. 3, 11",
  // "Spt. 4 Reg. 5, 14". A book written Ev./Eu./Ep./Act.Ap./Apoc. is always biblical; any other name counts only
  // right after LXX / Spt. / Sept. / NT. (or after a reference that did, with , or ; between), since the same
  // abbreviations name classical works too (Ar. Ec. = Ecclesiazusae, Luc. = Lucian ...).
  // Book key -> TLG work in the library: NT = tlg0031 (Perseus), Septuagint = tlg0527 (First1KGreek).
  var NT_WORKS="Matt Mark Luke John Acts Rom 1Cor 2Cor Gal Eph Phil Col 1Thess 2Thess 1Tim 2Tim Titus Phlm Heb Jas 1Pet 2Pet 1John 2John 3John Jude Rev".split(" ");
  var BIB={};
  NT_WORKS.forEach(function(k,i){BIB[k]="tlg0031.tlg"+("00"+(i+1)).slice(-3)});
  var LXX_WORKS={Gen:1,Exod:2,Lev:3,Num:4,Deut:5,Josh:6,Judg:8,Ruth:10,"1Kgdms":11,"2Kgdms":12,"3Kgdms":13,"4Kgdms":14,
    "1Chr":15,"2Chr":16,"1Esdr":17,"2Esdr":18,Esth:19,Jdt:20,Tob:21,"1Macc":23,"2Macc":24,"3Macc":25,"4Macc":26,
    Ps:27,Odes:28,Prov:29,Eccl:30,Song:31,Job:32,Wis:33,Sir:34,PsSol:35,Hos:36,Amos:37,Mic:38,Joel:39,Obad:40,
    Jonah:41,Nah:42,Hab:43,Zeph:44,Hag:45,Zech:46,Mal:47,Isa:48,Jer:49,Bar:50,Lam:51,EpJer:52,Ezek:53,Sus:54,Dan:56,Bel:58};
  var LXX={};
  for(var k in LXX_WORKS) LXX[k]="tlg0527.tlg"+("00"+LXX_WORKS[k]).slice(-3);
  // OSIS book names (Abbott-Smith) that differ from the keys above
  var OSIS={"1Sam":"1Kgdms","2Sam":"2Kgdms","1Kgs":"3Kgdms","2Kgs":"4Kgdms","1Esd":"1Esdr","2Esd":"2Esdr",
    Ezra:"2Esdr",Neh:"2Esdr",PssSol:"PsSol",Qoh:"Eccl",Cant:"Song",SusTh:"Sus",BelTh:"Bel",AddEsth:"Esth",
    Sirach:"Sir",Wisd:"Wis",Tobit:"Tob",Judith:"Jdt"};
  function workFor(key,lxx){return lxx?(LXX[key]||BIB[key]):(BIB[key]||LXX[key])}

  function tab(o){var m={}; for(var k in o) o[k].split(" ").forEach(function(a){m[a]=k}); return m}
  var GOSPEL=tab({Matt:"matt mt matth mat",Mark:"marc mc mar mk",Luke:"luc lc lk",John:"jo io joh ioh ioann jn"});
  var EPIST=tab({Rom:"rom",Cor:"cor",Gal:"gal",Eph:"eph",Phil:"phil php",Col:"col",Thess:"thess thes th",Tim:"ti tim",
    Titus:"tit",Phlm:"philem phlm",Heb:"hebr heb",Jas:"jac iac ja ia jas",Pet:"pet petr",John:"jo io joh ioh ioann",Jude:"jud iud"});
  var NUMBERED={Cor:1,Thess:1,Tim:1,Pet:1,John:1};
  var NTN=tab({Matt:"matt mt matth mat",Mark:"marc mc mar mk",Luke:"luc lc lk",John:"jo io joh ioh jn",Acts:"act actap acta",
    Rom:"rom",Cor:"cor",Gal:"gal",Eph:"eph",Phil:"phil php",Col:"col",Thess:"thess thes th",Tim:"tim ti",Titus:"tit",
    Phlm:"philem phlm",Heb:"hebr heb",Jas:"jac iac jas",Pet:"petr pet",Jude:"jud iud",Rev:"apoc"});
  var OT1=tab({Gen:"ge gen gn",Exod:"ex exod",Lev:"le lev lv",Num:"nu num",Deut:"de deut dt",Josh:"jo jos ios josue",
    Judg:"jd jdc jud iud judic",Ruth:"ru ruth",Esth:"es est esth",Jdt:"ju iu jdt judith",Tob:"to tob",Ps:"ps psa",
    Odes:"od odae",Prov:"pr prov",Eccl:"ec eccl eccles qo",Song:"ca cant",Job:"jb ib job iob",Wis:"wi sap",
    Sir:"si sir eccli",Hos:"ho os osee",Amos:"am",Mic:"mi mich",Joel:"jl ioel joel",Obad:"ob abd",Jonah:"jn ion jon",
    Nah:"na",Hab:"hb hab ha",Zeph:"ze so soph",Hag:"hg ag agg",Zech:"za zach zac",Mal:"ma mal",Isa:"is isa",
    Jer:"je ie ier jer",Bar:"ba bar",Lam:"la lam thr",Ezek:"ez ezech",Dan:"da dan",Sus:"su sus",Bel:"bel",PsSol:"psal"});
  var OTN=tab({Kgdms:"ki re reg rois regn kgdms",Chr:"ch par paral chr",Macc:"ma mac macc mach",Esdr:"es esd esdr"});
  function ntBook(n,ab){                                  // "Ev"/"Eu"/"Ep" + name
    var m=/^(ev|eu|ep)(.+)$/.exec(ab);
    if(m){
      if(m[1]!=="ep"){var g=GOSPEL[m[2]]; return g&&!n?g:null}
      var e=EPIST[m[2]]; if(!e) return null;
      if(NUMBERED[e]) return n&&+n<=(e==="John"?3:2)?n+e:null;
      return n?null:e;
    }
    if(ab==="actap") return n?null:"Acts";
    if(ab==="apoc") return n?null:"Rev";
    return null;
  }
  function markedBook(kind,n,ab){
    if(kind==="NT"){
      var b=NTN[ab]; if(!b) return null;
      if(NUMBERED[b]) return n&&+n<=(b==="John"?3:2)?n+b:(b==="John"&&!n?"John":null);
      return n?null:b;
    }
    if(n){var k=OTN[ab]; return k&&+n<=(k==="Kgdms"?4:k==="Macc"?4:2)?n+k:null}
    return OT1[ab]||null;
  }
  var CIT=/(?:([1-4])\s*)?((?:Ev|Eu|Ep)\.\s*\p{Lu}\p{Ll}+|Act\.?\s*Ap|Apoc|\p{Lu}\p{Ll}{0,6})\.?\s*(\d{1,3})(?:\s*\(\d{1,3}\))?(?:\s*([.,:])\s*(\d{1,3}))?/gu;
  var ONE={Jude:1,Phlm:1,"2John":1,"3John":1,Obad:1};      // one chapter: "Ep.Jud. 12" is verse 12
  var MARK=/(?:^|[^\p{L}])(LXX|Lxx|Spt\.?|Sept\.?|NT\.?|N\.\s?T\.|NTest\.)\s*$/u;
  function find(s){                                      // -> [{a,b,key,c,v,g}]
    var out=[], m, last=null;
    CIT.lastIndex=0;
    while((m=CIT.exec(s))){
      var n=m[1]||"", ab=bare(m[2]), a=m.index, key=null, kind=null;
      var before=s.slice(Math.max(0,a-12),a), mk=MARK.exec(before);
      key=ntBook(n,ab); if(key) kind="NT";
      if(!key){
        if(mk) kind=/^(LXX|Lxx|Sp|Se)/.test(mk[1])?"OT":"NT";
        else if(last&&/^\s*[,;]\s*(?:cf\.\s*)?$/.test(s.slice(last.end,a))) kind=last.kind;
        if(kind) key=markedBook(kind,n,ab);
      }
      if(!key){CIT.lastIndex=m.index+1; continue}        // try again from the next letter ("4" may belong to "LXX 4Re.")
      var lxx=kind==="OT", end=a+m[0].length;
      if(ONE[key]){
        end=a+m[0].indexOf(m[3],(m[1]||"").length+m[2].length)+m[3].length;
        out.push({a:a,b:end,key:key,c:1,v:+m[3],g:lxx}); last={end:end,kind:kind}; CIT.lastIndex=end; continue;
      }
      if(!m[5]){CIT.lastIndex=m.index+1; continue}      // a chapter alone: too easily something else
      out.push({a:a,b:end,key:key,c:+m[3],v:+m[5],g:lxx});
      if(m[4]!==","){                                    // "Act.Ap. 1.5, 11.16": more chapter.verse pairs of the same book
        var re=new RegExp("^(\\s*[,;]\\s*)(\\d{1,3})(?:\\s*\\(\\d{1,3}\\))?\\s*\\"+m[4]+"\\s*(\\d{1,3})(?![\\d.]*\\p{L})","u"), r;
        while((r=re.exec(s.slice(end)))){
          out.push({a:end+r[1].length,b:end+r[0].length,key:key,c:+r[2],v:+r[3],g:lxx}); end+=r[0].length;
        }
      }
      last={end:end,kind:kind}; CIT.lastIndex=end;
    }
    return out;
  }
  function citeUrl(w,r){return "greekreader://cite?w="+encodeURIComponent(w)+"&r="+encodeURIComponent(r)}
  function bibLink(el,r){
    var w=workFor(r.key,r.g); if(!w) return false;
    el.classList.add("lxref"); el.setAttribute("href",citeUrl(w,r.c+"."+r.v)); return true;
  }
  function osisTarget(o){                                // "John.13.35", "LXX:Sir.34.30", "Matt.3.6-Matt.3.8"
    var m=/^(LXX:)?([1-4]?[A-Za-z]+)\.(\d+)(?:\.(\d+))?/.exec(o||""); if(!m) return null;
    var key=OSIS[m[2]]||m[2];
    return {key:key,g:!!m[1],c:+m[3],v:m[4]?+m[4]:1};
  }
  function linkRefs(root){
    [].forEach.call(root.querySelectorAll("[data-osis]"),function(el){
      var t=osisTarget(el.getAttribute("data-osis")); if(!t||!workFor(t.key,t.g)) return;
      if(el.tagName.toLowerCase()==="a"){bibLink(el,t); return}
      var a=document.createElement("a");                // an <a> inside, so a tap opens it
      while(el.firstChild) a.appendChild(el.firstChild);
      el.appendChild(a); bibLink(a,t);
    });
    var nodes=[], s="", w=document.createTreeWalker(root,NodeFilter.SHOW_TEXT,null), n, lastBlock=null;
    while((n=w.nextNode())){
      if(n.parentElement.closest(".lxref")) continue;
      var blk=n.parentElement.closest("p,div,li,ul,ol,blockquote,td");
      if(nodes.length&&blk!==lastBlock) s+="\u0002";
      lastBlock=blk; nodes.push({n:n,a:s.length}); s+=n.data;
    }
    var refs=find(s).filter(function(r){return workFor(r.key,r.g)});
    for(var q=refs.length-1;q>=0;q--){
      var r=refs[q];
      for(var z=nodes.length-1;z>=0;z--){
        var nd=nodes[z], a=Math.max(r.a,nd.a), b=Math.min(r.b,nd.a+nd.n.data.length);
        if(a>=b) continue;
        var node=nd.n; node.splitText(b-nd.a); var mid=node.splitText(a-nd.a);
        var x=document.createElement("a"); bibLink(x,r);
        mid.parentNode.insertBefore(x,mid); x.appendChild(mid);
      }
    }
  }

  // ---- classical citations (LSJ, Middle Liddell) ----
  // lsj_works.json: "Pl.|Lg." -> "0059.034", "Hdt.|" -> "0016.001"; "n": authors whose works are picked by the
  // first number (D. 18.42 = speech 18, section 42). In the entries an author is in small capitals and a title in
  // italics; a title without an author belongs to the author named last ("Pl. Lg. 880e, R. 409c").
  var CREF=/^(\s*)(\d+(?:[a-e]\d*)?(?:\.\d+(?:[a-e]\d*)?)*)/;
  function sc(el){return /small-caps/i.test(el.getAttribute("style")||"")}
  function ital(el){var t=el.tagName.toLowerCase(); return t==="i"||t==="em"||/italic/i.test(el.getAttribute("style")||"")}
  function workOf(a,t,ref){                              // -> {w: "0059.034", r: "880e"} or null
    var W=LW.w, N=LW.n, k=t?[a+"|"+t,t+"|","|"+t]:[a+"|"];
    function byNum(m){                                   // the first number picks the work (D. 18.42, Pl. Alc. 1.122c)
      var first=ref.split(".")[0], x=m[first]; if(!x) return null;
      var rest=ref.split(".").slice(1).join("."); return {w:x[0],r:x[1]?(rest||"1"):ref};
    }
    if(W[k[0]]) return {w:W[k[0]],r:ref};
    if(t&&N[a+"|"+t]) return byNum(N[a+"|"+t]);
    for(var i=1;i<k.length;i++) if(W[k[i]]) return {w:W[k[i]],r:ref};
    if(!t&&N[a]) return byNum(N[a]);
    return null;
  }
  function clink(node,start,len,hit){                     // wrap node.data[start, start+len) in a link
    node.splitText(start+len); var mid=node.splitText(start);
    var x=document.createElement("a"); x.className="lxcl";
    x.setAttribute("href",citeUrl("tlg"+hit.w.replace(".",".tlg"),hit.r));
    mid.parentNode.insertBefore(x,mid); x.appendChild(mid);
    return x;
  }
  function linkClassical(root){
    var author="";
    [].slice.call(root.querySelectorAll("*")).forEach(function(el){
      if(el.closest(".lxref,.lxcl")) return;
      var isSC=sc(el), isI=!isSC&&ital(el); if(!isSC&&!isI) return;
      if(el.querySelector("i,em,[style]")) return;        // innermost element only
      var t=el.textContent.replace(/\s+/g," ").trim(); if(!t) return;
      if(isSC){if(/^(LXX|Id\.?|cf\.?|v\.)$/i.test(t)) return; author=t}
      var n=el.nextSibling; if(!n||n.nodeType!==3) return;
      var m=CREF.exec(n.data); if(!m) return;
      var hit=workOf(isSC?t:author,isSC?"":t,m[2]); if(!hit) return;
      var parts=m[2].split(".").length, x=clink(n,m[1].length,m[2].length,hit);
      // "Il. 5.34, 11.441" / "A. Ag. 701, 1087": more references to the same work, same shape
      var tail=x.nextSibling, re=/^(\s*,\s*)(\d+(?:[a-e]\d*)?(?:\.\d+(?:[a-e]\d*)?)*)(?![\w.]*\p{L})/u, c;
      while(tail&&tail.nodeType===3&&(c=re.exec(tail.data))&&c[2].split(".").length===parts){
        var h2=workOf(isSC?t:author,isSC?"":t,c[2]); if(!h2) break;
        x=clink(tail,c[1].length,c[2].length,h2); tail=x.nextSibling;
      }
    });
  }

  // ---- showing a dictionary ----
  var body=document.getElementById("b");
  window.Lex={
    show:function(entries,classical,y){
      body.innerHTML="";
      entries.forEach(function(h){
        var e=document.createElement("div"); e.className="lx-entry"; e.appendChild(clean(h));
        try{ linkRefs(e); if(classical) linkClassical(e) }catch(err){}
        body.appendChild(e);
      });
      window.scrollTo(0,y||0);
      if(y) setTimeout(function(){window.scrollTo(0,y)},60);
    },
    message:function(t,err){
      body.innerHTML=""; var p=document.createElement("p"); p.className="lx-msg"+(err?" err":""); p.textContent=t; body.appendChild(p);
    },
    y:function(){return window.scrollY|0}
  };
})();
