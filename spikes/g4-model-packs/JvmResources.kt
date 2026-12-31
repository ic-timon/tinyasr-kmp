import tinyasr.*
private class ResourceAnchor
fun sharedSource(local: ModelSource): ModelSource = ModelSource.resources(ResourceAnchor::class.java, "/packs/common/")
