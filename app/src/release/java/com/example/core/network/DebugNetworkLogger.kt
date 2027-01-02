package com.example.core.network

import okhttp3.OkHttpClient

internal fun OkHttpClient.Builder.attachDebugHttpLogging(): OkHttpClient.Builder = this
