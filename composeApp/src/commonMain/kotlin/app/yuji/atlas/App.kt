package app.yuji.atlas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import app.yuji.atlas.ui.theme.AtlasTheme
import app.yuji.atlas.ui.theme.paperFibers
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 应用入口。C01 只验证三端能构建、能启动；地图与数据在后续提交逐个接入。
 */
@Composable
fun App() {
    AtlasTheme {
        Surface(modifier = Modifier.fillMaxSize().paperFibers()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("禹迹", style = MaterialTheme.typography.headlineLarge)
                Spacer(Modifier.height(8.dp))
                Text("Tracks of Yu", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(24.dp))
                Text("疆域与行迹，逐年在场", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
