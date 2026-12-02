/**
 * 文件作用：校验实例页标题中的主机名提取与拼接规则。
 */
package com.dshmobile.app

import com.dshmobile.app.feature.instance.InstanceTitle
import org.junit.Assert.assertEquals
import org.junit.Test

class InstanceTitleTest {
    @Test
    fun appendsShortTailnetHost() {
        assertEquals(
            "web · tdc（desktop）",
            InstanceTitle.format(
                instanceName = "web · tdc",
                machineLabel = "tdc",
                baseUrl = "https://desktop.tailxxxx.ts.net:8443",
                tailnetHost = "desktop.tailxxxx.ts.net",
            ),
        )
    }

    @Test
    fun fallsBackToBaseUrlHost() {
        assertEquals(
            "web · tdc（desktop）",
            InstanceTitle.format(
                instanceName = "web · tdc",
                machineLabel = "tdc",
                baseUrl = "https://desktop.tailxxxx.ts.net:8443",
                tailnetHost = null,
            ),
        )
    }

    @Test
    fun fallsBackToMachineLabel() {
        assertEquals(
            "web · tdc（desktop）",
            InstanceTitle.format(
                instanceName = "web · tdc",
                machineLabel = "desktop",
                baseUrl = null,
                tailnetHost = null,
            ),
        )
    }

    @Test
    fun keepsIpAddress() {
        assertEquals(
            "web · tdc（100.64.1.2）",
            InstanceTitle.format(
                instanceName = "web · tdc",
                machineLabel = null,
                baseUrl = "https://100.64.1.2:8443",
                tailnetHost = null,
            ),
        )
    }

    @Test
    fun avoidsDuplicatingHostInName() {
        assertEquals(
            "web · desktop",
            InstanceTitle.format(
                instanceName = "web · desktop",
                machineLabel = null,
                baseUrl = "https://desktop.tailxxxx.ts.net:8443",
                tailnetHost = null,
            ),
        )
    }

    @Test
    fun usesHostWhenNameMissing() {
        assertEquals(
            "desktop",
            InstanceTitle.format(
                instanceName = " ",
                machineLabel = null,
                baseUrl = "https://desktop.tailxxxx.ts.net:8443",
                tailnetHost = null,
            ),
        )
    }
}
