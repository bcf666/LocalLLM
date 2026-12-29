package com.local.llm.data.download

class HfMirrorSource : HfSource(
    baseUrl = "https://hf-mirror.com",
    kind = SourceKind.MIRROR
)
