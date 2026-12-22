# Entity tagger tools

Scripts that build and check the background tagging model. The design and the pass lines are in [docs/entity_tagger.md](../../docs/entity_tagger.md).

## Setup

Python 3.13 and Node 22 (for ICU word segments), no GPU:

```sh
pip install torch transformers tokenizers safetensors onnx onnxruntime pyarrow huggingface_hub lxml
hf download intfloat/multilingual-e5-small --revision 614241f622f53c4eeff9890bdc4f31cfecc418b3 --local-dir e5
```

Labeling also needs [llama.cpp](https://github.com/ggml-org/llama.cpp) and `google/gemma-4-E4B-it-qat-q4_0-gguf` (Apache-2.0). Build llama.cpp for the machine's own CPU; a generic build was several times slower.

## Steps

Keep `work/` outside the repository. It holds page texts that belong to their authors.

```sh
python collect_pages.py work                                  # 2,340 pages from pinned public datasets
node segment.js work/pages.json work/segments.json
llama-server -m gemma-4-E4B_q4_0-it.gguf --port 8091 -c 12288 -np 6 --jinja --swa-full
python label_pages.py work                                    # tags for training, about 70 minutes on 4 cores
python train.py work --encoder e5 --name model --seed 0       # about 30 minutes on 4 cores, 6 GB of memory
python evaluate.py work/model/test.jsonl                      # prints PASS or FAIL
```

| File | Purpose |
| :--- | :--- |
| `common.py` | Tag identity, model input, vocabulary trimming, and span rules. The app must match it |
| `predict.py` | Tags pages with a trained model; rerun it after changing the span rules |
| `evaluate.py` | Scores and pass lines. Takes any JSON lines of `{"n": page number, "tags": [...]}`, so results from a phone can be checked too |
| `baseline.py` | Scores today's matching on the same pages |
| `gold.jsonl` | Expected tags of the test pages |

## Training labels

Do not train on Gemini Nano output: the [ML Kit GenAI terms](https://developers.google.com/ml-kit/genai-terms) forbid using the service to develop competing models or to replicate it.
