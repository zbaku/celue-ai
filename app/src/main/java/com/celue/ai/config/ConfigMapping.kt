package com.celue.ai.config

import com.celue.ai.context.TokenBudget

fun StrategyConfig.contextBudget(): TokenBudget = TokenBudget(
    maxInputTokens = context.maxInputTokens,
    summaryTargetChars = context.summaryMaxChars,
    recentRounds = context.maxRoundsBeforeSummary,
)

fun StrategyConfig.toolOutputMaxChars(): Int = context.toolOutputMaxChars

fun StrategyConfig.memoryTopK(): Int = context.memoryTopK
