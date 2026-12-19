"""离线检索质量评测：Hit@3 与 MRR，防止只增加语料、不验证能否查到。"""
import json
import os
import sys

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..")))
from app.rag.retriever import knowledge_base


def main() -> int:
    path = os.path.join(os.path.dirname(__file__), "eval_queries.json")
    with open(path, "r", encoding="utf-8") as fh:
        cases = json.load(fh)
    hits = 0
    rr = 0.0
    failures = []
    for case in cases:
        results = knowledge_base.search(case["query"], top_k=3)
        if case.get("expectEmpty"):
            ok = not results
            rank = None
        else:
            rank = next((i for i, row in enumerate(results, 1)
                         if any(term in (row["title"] + row["documentTitle"])
                                for term in case["expect"])), None)
            ok = rank is not None
        if ok:
            hits += 1
            rr += 1.0 / (rank or 1)
        else:
            failures.append((case["query"], [r["documentTitle"] for r in results]))
    total = len(cases)
    print(json.dumps({"cases": total, "hitAt3": round(hits / total, 4),
                      "mrr": round(rr / total, 4), "failures": failures}, ensure_ascii=False, indent=2))
    return 0 if hits == total else 1


if __name__ == "__main__":
    raise SystemExit(main())
