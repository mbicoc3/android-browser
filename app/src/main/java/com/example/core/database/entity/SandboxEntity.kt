package com.example.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.core.ui.theme.DEFAULT_SANDBOX_COLOR_HEX

@Entity(
    tableName = "sandboxes",
    indices = [
        Index(value = ["profileName"], unique = true),
        Index(value = ["lastUsedAt"])
    ]
)
data class SandboxEntity(
    @PrimaryKey val id: String,
    val name: String,
    val profileName: String,
    val pinnedDomain: String = "",
    val startUrl: String = "",
    val colorHex: Long = DEFAULT_SANDBOX_COLOR_HEX,
    val iconKey: String = "work",
    val keepLongTerm: Boolean = true,
    val preferredCredentialId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long = System.currentTimeMillis()
)
