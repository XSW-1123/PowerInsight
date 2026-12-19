"""可追溯电力运维知识库：混合检索、来源元数据、版本展示与领域改写。"""
import json
import logging
import math
import os
import re
from collections import Counter
from dataclasses import dataclass, field
from typing import Dict, List, Optional, Tuple

import jieba

from app.config import get_settings
from app.llm.client import llm_client

logger = logging.getLogger(__name__)
DATA_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(__file__))), "data", "knowledge")
_MAX_CHUNK_CHARS = 600
_MIN_CHUNK_CHARS = 120
_RRF_K = 60

_DOMAIN_WORDS = [
    "接地刀闸", "隔离开关", "断路器", "工作票", "操作票", "唱票复诵", "模拟预演",
    "干式变压器", "蓄电池", "直流屏", "绝缘监测", "相对温差", "红外诊断", "预防性试验",
    "安全工器具", "高压电工", "特种作业", "配电房", "开关柜", "电容补偿", "水浸", "烟感",
    "遥测", "遥信", "保供电", "消缺", "缺陷分级", "一患一档", "数据质量", "Modbus-RTU",
]
for _word in _DOMAIN_WORDS:
    jieba.add_word(_word)

_STOP_WORDS = {
    "怎么", "如何", "怎么办", "处理", "请问", "一下", "什么", "哪些", "是否", "可以", "应该",
    "需要", "的", "了", "吗", "呢", "我", "你", "您", "我们", "告诉", "帮我", "查一下", "进行",
}
_QUERY_SYNONYMS = {
    "地线": "接地线 接地措施",
    "刀闸": "隔离开关 接地刀闸",
    "电瓶": "蓄电池 直流屏 鼓胀",
    "鼓包": "蓄电池 鼓胀",
    "电池": "蓄电池 直流电源",
    "发烫": "过热 温升 红外诊断",
    "发热": "过热 温升 红外诊断",
    "跳闸": "保护动作 停电 故障",
    "没电": "停电 失电 应急",
    "停电": "突发停电 应急 备用电源",
    "着火": "电气火灾 消防",
    "冒烟": "电气火灾 异常 停运",
    "进水": "水浸 防汛 积水",
    "漏水": "水浸 防汛 积水",
    "电容柜": "电容器 无功补偿",
    "电工证": "高压电工 特种作业 资质 复审",
    "年检": "预防性试验 定检 报告",
    "交接": "交接班 运行日志",
    "图纸": "一次接线图 技术档案",
    "测温": "红外诊断 相对温差",
    "遥测": "现场遥测 数据质量 传感器",
}


@dataclass
class Doc:
    doc_id: str
    title: str
    content: str
    tokens: List[str] = field(default_factory=list)
    tf: Counter = field(default_factory=Counter)
    vector: Optional[List[float]] = None
    metadata: Dict[str, object] = field(default_factory=dict)


class KnowledgeBase:
    """加载 Markdown 与 sources.json；官方资料和项目自编资料分级展示。"""

    def __init__(self) -> None:
        self.docs: List[Doc] = []
        self.df: Counter = Counter()
        self.avg_len: float = 0.0
        self.vector_ready: bool = False
        self.sources: Dict[str, Dict[str, object]] = {}
        self._load()
        self._build_vectors()

    def _load(self) -> None:
        if not os.path.isdir(DATA_DIR):
            return
        registry_path = os.path.join(DATA_DIR, "sources.json")
        if os.path.isfile(registry_path):
            with open(registry_path, "r", encoding="utf-8") as fh:
                self.sources = {item["file"]: item for item in json.load(fh)}
        for name in sorted(os.listdir(DATA_DIR)):
            if not name.endswith(".md"):
                continue
            path = os.path.join(DATA_DIR, name)
            with open(path, "r", encoding="utf-8") as fh:
                raw = fh.read()
            metadata = self.sources.get(name, {
                "documentTitle": name[:-3], "publisher": "未登记来源（待复核）",
                "sourceUrl": "", "authority": "REVIEW_REQUIRED", "official": False,
                "reviewRequired": True, "topics": [], "version": "未登记版本",
            })
            topics = metadata.get("topics") or []
            topic_text = " ".join(str(t) for t in topics)
            for idx, (title, content) in enumerate(self._split_blocks(raw)):
                # 标题和主题加权，正文仍保持完整用于答案引用。
                tokens = (self._tokenize(title) * 2 + self._tokenize(topic_text) * 2
                          + self._tokenize(content))
                doc = Doc(doc_id=f"{name}#{idx}", title=title, content=content.strip(),
                          tokens=tokens, tf=Counter(tokens), metadata=metadata)
                self.docs.append(doc)
                for tok in set(tokens):
                    self.df[tok] += 1
        self.avg_len = sum(len(d.tokens) for d in self.docs) / max(len(self.docs), 1)

    @staticmethod
    def _split_blocks(raw: str) -> List[Tuple[str, str]]:
        units: List[Tuple[str, str]] = []
        cur_title = "概述"
        buf: List[str] = []
        for line in raw.splitlines():
            if line.startswith("## "):
                if buf:
                    units.extend((cur_title, text) for text in _sub_split(cur_title, "\n".join(buf)))
                    buf = []
                cur_title = line[3:].strip()
            elif line.startswith("# "):
                continue
            else:
                buf.append(line)
        if buf:
            units.extend((cur_title, text) for text in _sub_split(cur_title, "\n".join(buf)))
        return units

    @staticmethod
    def _tokenize(text: str) -> List[str]:
        return [t.strip() for t in jieba.lcut(text) if t.strip() and not t.isspace()]

    def _build_vectors(self) -> None:
        if not (get_settings().embed_enabled and self.docs):
            return
        texts = [f"{d.title}\n{d.content}" for d in self.docs]
        vectors: List[Optional[List[float]]] = []
        for i in range(0, len(texts), 32):
            part = llm_client.embed(texts[i:i + 32])
            if part is None:
                logger.warning("语料向量化失败，知识库回退纯 BM25 检索")
                return
            vectors.extend(part)
        if len(vectors) != len(self.docs):
            return
        for doc, vec in zip(self.docs, vectors):
            doc.vector = vec
        self.vector_ready = True
        logger.info("知识库向量通道就绪：%d 个知识块", len(self.docs))

    @staticmethod
    def _cosine(a: List[float], b: List[float]) -> float:
        dot = norm_a = norm_b = 0.0
        for x, y in zip(a, b):
            dot += x * y
            norm_a += x * x
            norm_b += y * y
        return dot / math.sqrt(norm_a * norm_b) if norm_a > 0 and norm_b > 0 else 0.0

    def _expanded_query(self, query: str) -> str:
        expansions = [value for key, value in _QUERY_SYNONYMS.items() if key in query]
        return " ".join([query] + expansions)

    def _bm25_rank(self, query: str, top_k: int) -> List[Tuple[float, Doc]]:
        q_tokens = list(dict.fromkeys(
            t for t in self._tokenize(self._expanded_query(query))
            if t not in _STOP_WORDS and (len(t) >= 2 or t.isascii())
        ))
        if not q_tokens:
            return []
        n = max(len(self.docs), 1)
        k1, b = 1.5, 0.75
        scored: List[Tuple[float, Doc]] = []
        for doc in self.docs:
            dl = len(doc.tokens) or 1
            score = 0.0
            for tok in q_tokens:
                tf = doc.tf.get(tok, 0)
                if tf == 0:
                    continue
                idf = math.log(1 + (n - self.df[tok] + 0.5) / (self.df[tok] + 0.5))
                score += idf * (tf * (k1 + 1)) / (tf + k1 * (1 - b + b * dl / self.avg_len))
            # 领域短语命中加权，避免仅靠“处理”等通用词返回无关文档。
            if score > 0 and len(query.strip()) >= 4 and query.strip() in (doc.title + doc.content):
                score *= 1.12
            # 同主题下优先有效权威版本；项目自编/旧版内容保留但降低默认排序。
            if doc.metadata.get("official"):
                score *= 1.10
            if doc.metadata.get("reviewRequired"):
                score *= 0.92
            if score > 0:
                scored.append((score, doc))
        scored.sort(key=lambda x: x[0], reverse=True)
        return scored[:top_k]

    def search(self, query: str, top_k: int = 3) -> List[Dict[str, object]]:
        bm25 = self._bm25_rank(query, top_k=max(top_k * 3, 8))
        if not self.vector_ready or not bm25:
            return self._format(bm25[:top_k])
        q_vec = llm_client.embed([self._expanded_query(query)])
        if not q_vec:
            return self._format(bm25[:top_k])
        q = q_vec[0]
        semantic = [(self._cosine(q, doc.vector), doc) for doc in self.docs if doc.vector]
        semantic = [x for x in sorted(semantic, key=lambda x: x[0], reverse=True)[:max(top_k * 3, 8)] if x[0] > 0]
        fused: Dict[str, Tuple[float, Doc]] = {}
        for rank, (_, doc) in enumerate(bm25):
            fused[doc.doc_id] = (1.0 / (_RRF_K + rank + 1), doc)
        for rank, (_, doc) in enumerate(semantic):
            gain = 1.0 / (_RRF_K + rank + 1)
            if doc.doc_id in fused:
                score, current = fused[doc.doc_id]
                fused[doc.doc_id] = (score + gain, current)
            else:
                fused[doc.doc_id] = (gain, doc)
        return self._format(sorted(fused.values(), key=lambda x: x[0], reverse=True)[:top_k])

    def search_with_rewrite(self, query: str, top_k: int = 3) -> Tuple[List[Dict[str, object]], bool]:
        hits = self.search(query, top_k=top_k)
        if hits:
            return hits, False
        keywords = [t for t in self._tokenize(self._expanded_query(query))
                    if len(t) >= 2 and t not in _STOP_WORDS]
        if not keywords:
            return hits, False
        rewritten = " ".join(dict.fromkeys(keywords))
        if rewritten == query.strip():
            return hits, False
        return self.search(rewritten, top_k=top_k), True

    @staticmethod
    def _format(docs: List[Tuple[float, Doc]]) -> List[Dict[str, object]]:
        results = []
        for score, doc in docs:
            meta = doc.metadata
            results.append({
                "docId": doc.doc_id, "title": doc.title, "content": doc.content,
                "score": round(score, 4), "documentTitle": meta.get("documentTitle", ""),
                "publisher": meta.get("publisher", ""), "sourceUrl": meta.get("sourceUrl", ""),
                "publishedAt": meta.get("publishedAt", ""), "accessedAt": meta.get("accessedAt", ""),
                "version": meta.get("version", ""), "authority": meta.get("authority", ""),
                "official": bool(meta.get("official", False)),
                "reviewRequired": bool(meta.get("reviewRequired", False)),
                "topics": meta.get("topics", []),
            })
        return results

    def stats(self) -> Dict[str, object]:
        source_rows = sorted(self.sources.values(), key=lambda x: str(x.get("documentTitle", "")))
        return {
            "chunks": len(self.docs),
            "documents": len(self.sources),
            "officialDocuments": sum(1 for x in source_rows if x.get("official")),
            "officialChunks": sum(1 for d in self.docs if d.metadata.get("official")),
            "reviewRequiredChunks": sum(1 for d in self.docs if d.metadata.get("reviewRequired")),
            "vectorReady": self.vector_ready,
            "retrievalChannels": 2 if self.vector_ready else 1,
            "embeddingDimension": len(self.docs[0].vector) if self.vector_ready and self.docs and self.docs[0].vector else None,
            "sources": [{
                "documentTitle": x.get("documentTitle"), "publisher": x.get("publisher"),
                "sourceUrl": x.get("sourceUrl"), "publishedAt": x.get("publishedAt"),
                "version": x.get("version"), "official": x.get("official"),
                "reviewRequired": x.get("reviewRequired"), "topics": x.get("topics"),
            } for x in source_rows],
        }


def _sub_split(title: str, text: str) -> List[str]:
    text = text.strip()
    if len(text) <= _MAX_CHUNK_CHARS:
        return [text] if text else []
    parts = [p.strip() for p in re.split(r"(?<=[。；;])", text) if p.strip()]
    chunks: List[str] = []
    buf = ""
    for part in parts:
        if buf and len(buf) + len(part) > _MAX_CHUNK_CHARS:
            chunks.append(buf)
            buf = part
        else:
            buf = f"{buf}{part}"
    if buf:
        chunks.append(buf)
    if len(chunks) >= 2 and len(chunks[-1]) < _MIN_CHUNK_CHARS:
        chunks[-2] += chunks.pop()
    return chunks


knowledge_base = KnowledgeBase()
