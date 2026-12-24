package app.tacet.chat.provider.direct

// Shortened answers of the real services, as they looked on 23 December 2026.

internal const val CLAUDE_MODELS = """{"data":[
    {"type":"model","id":"claude-opus-5-6","display_name":"Claude Opus 5.6","max_input_tokens":1000000,"max_tokens":128000,
     "capabilities":{"image_input":{"supported":true},"effort":{"supported":true,"low":{"supported":true},"medium":{"supported":true},"high":{"supported":true},
        "xhigh":{"supported":true},"max":{"supported":true}},
       "thinking":{"supported":true,"types":{"adaptive":{"supported":true},"disabled":{"supported":false},"enabled":{"supported":false}}}}},
    {"type":"model","id":"claude-haiku-4-5-20251001","display_name":"Claude Haiku 4.5","max_input_tokens":200000,"max_tokens":64000,
     "capabilities":{"effort":{"supported":false,"low":{"supported":false},"xhigh":null},
       "thinking":{"supported":true,"types":{"adaptive":{"supported":false},"disabled":{"supported":true},"enabled":{"supported":true}}}}}
    ],"has_more":false}"""

internal const val OPENAI_MODELS = """{"object":"list","data":[
    {"id":"text-embedding-3-large","object":"model"},{"id":"gpt-6.2-sol","object":"model"},{"id":"gpt-image-3","object":"model"}]}"""

internal const val PUBLIC_MODELS = """{"data":[
    {"id":"openai/gpt-6.2-sol-pro","name":"OpenAI: GPT-6.2 Sol Pro","pricing":{"prompt":"0.00002","completion":"0.0001"},
     "architecture":{"input_modalities":["text"],"output_modalities":["text"]}},
    {"id":"openai/gpt-6.2-sol","name":"OpenAI: GPT-6.2 Sol","context_length":1050000,
     "pricing":{"prompt":"0.000002","completion":"0.00001","input_cache_read":"0.0000001","input_cache_write":"0.0000025",
       "overrides":[{"min_prompt_tokens":272000,"prompt":"0.000004","completion":"0.000015","input_cache_read":"0.0000002"}]},
     "reasoning":{"mandatory":true,"supported_efforts":["max","xhigh","high","medium","low"],"default_effort":"medium"},
     "architecture":{"input_modalities":["file","image","text"],"output_modalities":["text"]}},
    {"id":"anthropic/claude-opus-5.6","name":"Anthropic: Claude Opus 5.6","context_length":1000000,
     "pricing":{"prompt":"0.000004","completion":"0.00002","input_cache_read":"0.0000002","input_cache_write":"0.000005"},
     "architecture":{"input_modalities":["text","image","file"],"output_modalities":["text"]}}
    ]}"""

/** Shortened from Tinfoil's real list. The last model is made up. */
internal const val TINFOIL_MODELS = """{"object":"list","data":[
    {"id":"deepseek-v4-1-flash","name":"DeepSeek V4.1 Flash","type":"chat","context_window":1048576,"reasoning":true,"multimodal":true,"tool_calling":true,
     "supported_efforts":["none","low","high","xhigh","max"],
     "pricing":{"inputTokenPricePer1M":0.6,"cachedInputTokenPricePer1M":0.01,"outputTokenPricePer1M":1.45,"requestPrice":0}},
    {"id":"gpt-oss-120b","name":"GPT-OSS 120B","type":"chat","context_window":131072,"reasoning":true,"multimodal":false,
     "supported_efforts":["low","medium","high"],
     "pricing":{"inputTokenPricePer1M":0.15,"outputTokenPricePer1M":0.6,"requestPrice":0}},
    {"id":"llama3-3-70b","name":"Llama 3.3 70B","type":"chat","context_window":131072,"reasoning":false,"supported_efforts":[],
     "pricing":{"inputTokenPricePer1M":1.75,"outputTokenPricePer1M":2.75,"requestPrice":0}},
    {"id":"gpt-oss-safeguard-120b","name":"Safeguard","type":"safety","endpoints":["/v1/chat/completions"]},
    {"id":"websearch","name":"Web search","type":"tool"},
    {"id":"no-price","type":"chat"}]}"""
