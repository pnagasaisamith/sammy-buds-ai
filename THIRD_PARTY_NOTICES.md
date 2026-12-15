# Third-Party Notices

## Licensing position

Sammy Buds AI is an **independent implementation**. No source code from either reference project is copied into it.

- **madesh-ops/realme-buds-control** (MIT). Its T310 protocol description (frame layout, command ids, payload layouts and test vectors) was used as interoperability documentation. The Kotlin and Python code here was written separately. Its MIT notice is reproduced below as attribution.
- **spizganed/QuickBuds** (GPL-3.0-or-later). Its protocol notes (`docs/OPPO-PROTOCOL.md`) and model table were read as documentation of facts about the wire format: command numbers, ANC bit values, push codes. No GPL source code, assets or text is included. So this project is not a derivative work and does not carry GPL obligations. If GPL code is ever copied in, the whole distributed app must then be licensed GPL-3.0-or-later.
- Command values and byte layouts were also confirmed independently by our own tests on a T310 (`docs/`, `test-runs/`).

### realme-buds-control: MIT License

```
Copyright (c) madesh-ops

Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
documentation files (the "Software"), to deal in the Software without restriction, including without limitation
the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to
permit persons to whom the Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial portions of
the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE
WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR
OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
```

## Libraries in the Android app (Apache License 2.0)

Kotlin standard library, kotlinx.coroutines, AndroidX Activity, Lifecycle, Jetpack Compose (UI, Material 3, BOM 2024.10.01). The full text is at https://www.apache.org/licenses/LICENSE-2.0.

## Algorithms

Biquad filters follow Robert Bristow-Johnson's "Audio EQ Cookbook" formulas. The pink-noise generator is Paul Kellet's public-domain filter.

"realme" is a trademark of its owner.
