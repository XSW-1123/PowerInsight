"""知识库 RAG 检索测试。"""
from app.rag.retriever import knowledge_base


def test_knowledge_base_is_loaded():
    assert len(knowledge_base.docs) > 0


def test_search_switchgear_ground_switch_returns_relevant_chunk():
    results = knowledge_base.search("接地刀闸位置异常如何处理", top_k=3)
    assert results, "应检索到结果"
    titles = " ".join(r["title"] for r in results)
    assert "开关柜" in titles or "接地" in titles


def test_search_meter_reading_anomaly():
    results = knowledge_base.search("电表读数异常 三相不平衡", top_k=3)
    assert results
    assert any("电表" in r["title"] or "读数" in r["title"] for r in results)


def test_knowledge_base_has_versioned_authoritative_sources():
    stats = knowledge_base.stats()
    assert stats["documents"] >= 30
    assert stats["chunks"] >= 180
    assert stats["officialDocuments"] >= 18
    assert stats["retrievalChannels"] in (1, 2)


def test_search_returns_traceable_citation_and_current_version():
    results = knowledge_base.search("红外测温相对温差95%是什么等级", top_k=3)
    assert results
    assert results[0]["sourceUrl"].startswith("http")
    assert results[0]["publisher"]
    assert results[0]["version"]
    assert "2025" in results[0]["version"]


def test_search_emergency_and_qualification_coverage():
    emergency = knowledge_base.search("突发停电电梯困人怎么办", top_k=3)
    qualification = knowledge_base.search("高压电工证多久复审一次", top_k=3)
    assert any("停电" in r["documentTitle"] for r in emergency)
    assert any("复审" in r["title"] for r in qualification)


def test_search_irrelevant_term_returns_low_or_empty():
    results = knowledge_base.search("今天晚饭吃什么", top_k=3)
    assert results == []


def test_empty_domain_question_does_not_fabricate_answer():
    assert knowledge_base.search("怎么处理", top_k=3) == []