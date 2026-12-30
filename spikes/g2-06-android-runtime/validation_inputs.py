"""Exact authorized model/PCM/reference bytes; verify before device transfer."""
import hashlib
from pathlib import Path

PINNED = {
 "models-粵語🙂/en-es-it-pt.tzf":"93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3",
 "models-粵語🙂/zh.tzf":"77e634e6b16298862169df056b9f279dc9d4fd13f982eccc4f690c86a35e1bdd",
 "models-粵語🙂/yue.tzf":"a1976fee77ded43003a17bfd6c77645b264c79b3d09543e2bb07d26fa648132c",
 "models-粵語🙂/silero_vad.onnx":"f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31",
 "models-粵語🙂/tinylid.bin":"fd4535843d26625a3267b5ca269e145007c62188da718672930bb409653e64bc",
 "models-粵語🙂/tinypar.tpar":"0a1d94dd4580a67ba3a38946ff66681e2640bf02e411604410a12b6103896ac9",
 "pcm/en.f32le":"06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f",
 "pcm/zh.f32le":"0a61d6c89eefb984c3bbccde0fb95497e5a1b3508f3f2c70da9996a5faf5d695",
 "pcm/yue.f32le":"113c076249fe0c8bae24544b93c0d3ba9a764ad3064e1fd2e67d663165f9af54",
 "pcm/silence.f32le":"eec19bc6af0b3b6dfb97a08782c65f4bb3c3203e789a015d2008b0d689ad08be",
 "reference/en.jsonl":"7d71a66d07181e481a5794a4e15df336d06d7b65af72de3879f59ccb1c9aadb2",
 "reference/zh.jsonl":"63936d1c7b93800fc595d1d14e898441657c7c39123f5afeb1c3738ee6dfa000",
 "reference/yue.jsonl":"8d8df54521a8d7ff9d5a4113afbe83ed6a1e390a3cc6b72a03c15573913b776e",
 "reference/silence.jsonl":"97b94340951620838e4b5d950bd58aea8e0135979e323a635df6c670543bcb58",
 "reference/en-repeat.jsonl":"8cf7670091785714e106e23bc86962c4dc3314e3c0e7afab9a2b371f613f4ece",
}

def verified_bytes(path, expected):
    if not path.is_file() or path.is_symlink() or not 0<path.stat().st_size<=64*1024*1024:
        raise ValueError("invalid pinned input path/size")
    data=path.read_bytes()
    if hashlib.sha256(data).hexdigest()!=expected:
        raise ValueError("pinned input digest mismatch")
    return data

def inputs(smoke, reference):
    paths={name:reference/name.removeprefix("reference/") if name.startswith("reference/") else smoke/name
           for name in PINNED}
    for name,path in paths.items():
        verified_bytes(path,PINNED[name])
    return paths
