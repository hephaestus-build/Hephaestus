# Attribution of the Kubernetes schemas

`scripts/update-kubernetes-schemas.ts` writes the JSON files in this directory and pins the commit of each source.
It removes the descriptions and the line breaks, and changes nothing else.

- `v*/`: [kubernetes-json-schema](https://github.com/yannh/kubernetes-json-schema), made from the API of Kubernetes.
  Copyright (C) 2017 Gareth Rushgrove. Copyright (C) 2017 Yanh Hamon.
  Licensed under the Apache License, Version 2.0: <https://www.apache.org/licenses/LICENSE-2.0>.
- `definitions/`: [CRDs-catalog](https://github.com/datreeio/CRDs-catalog), under this license:

```text
MIT License

Copyright (c) 2022 datree.io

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
```
