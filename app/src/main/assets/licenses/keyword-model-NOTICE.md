# Notice: Tidilo keyword model v1

Applies to `tidilo-keyword-model-v1.onnx` and `tidilo-keyword-model-v1-vocab.txt`, published by the [Tidilo](https://github.com/bubblespark/Tidilo) project.

## Licence

Creative Commons Attribution-ShareAlike 4.0 International (CC BY-SA 4.0), full text in `tidilo-keyword-model-v1-LICENSE.txt` and at https://creativecommons.org/licenses/by-sa/4.0/. The MIT licence of the Tidilo app does not cover these files.

## Base model

Fine-tuned from [microsoft/Multilingual-MiniLM-L12-H384](https://huggingface.co/microsoft/Multilingual-MiniLM-L12-H384), licence MIT (text below).

**Changes:** the vocabulary was cut to Japanese and English pieces, a new output layer marks names in a text, the weights were changed by training, and the result was converted to ONNX and stored as INT8.

It was trained on the scores of models that were fine-tuned from [ku-nlp/deberta-v3-base-japanese](https://huggingface.co/ku-nlp/deberta-v3-base-japanese) (Apache-2.0). Those models are not part of this release.

## Training data

No training text is part of this release.

- **ner-wikipedia-dataset**, developed by Stockmark Inc., https://github.com/stockmarkteam/ner-wikipedia-dataset, CC BY-SA 3.0. Text by the contributors of the Japanese Wikipedia. Its types were mapped to the kinds of this model.
- **Few-NERD**: Ding, Xu, Chen, Wang, Han, Xie, Zheng, Liu, "Few-NERD: A Few-shot Named Entity Recognition Dataset", ACL 2021, https://github.com/thunlp/Few-NERD, CC BY-SA 4.0. Text by the contributors of the English Wikipedia. A part of the sentences was used; its types were mapped to the kinds of this model.
- **Japanese and English Wikipedia**, dumps of 2026-12-01, by their contributors, CC BY-SA 4.0. Labels were added from links, bold titles, and Wikidata types.
- **Wikidata**, CC0 1.0: kinds of the labels and lists of names.
- **Common Crawl**, crawl CC-MAIN-2026-51: titles and descriptions of web pages, labelled by Gemma 4 12B. The texts belong to their sites.
- **Synthetic texts**, written and labelled by Gemma 4 12B (Google, Apache-2.0).

## MIT licence of the base model

    The MIT License (MIT)

    Copyright (c) Microsoft Corporation

    Permission is hereby granted, free of charge, to any person obtaining a copy
    of this software and associated documentation files (the "Software"), to deal
    in the Software without restriction, including without limitation the rights
    to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
    copies of the Software, and to permit persons to whom the Software is
    furnished to do so, subject to the following conditions:

    The above copyright notice and this permission notice shall be included in all
    copies or substantial portions of the Software.

    THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
    IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
    FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
    AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
    LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
    OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
    SOFTWARE.

