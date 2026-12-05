package app.yuji.atlas.core

/**
 * JVM（测试/桌面）：进程内存储。
 * 桌面不再是发布目标，这里不做 OS keyring 接入——避免给测试引入宿主机依赖。
 */
actual fun platformSecretStore(): SecretStore = InMemorySecretStore()
