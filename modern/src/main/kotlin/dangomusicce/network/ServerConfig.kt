package dangomusicce.network

object ServerConfig {
    private val builder = PolicyBuilder()
    val policy = ConfiguredServerPolicy(object : ServerSettings {
        override fun flag(key: String, default: Boolean, help: String): () -> Boolean =
            builder.comment(help).define(key, default)::get

        override fun integer(key: String, default: Int, min: Int, max: Int, help: String): () -> Int =
            builder.comment(help).defineInRange(key, default, min, max)::get
    })
    @JvmField val SPEC = builder.build()
}
