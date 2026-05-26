import java.io.*

class ConfiguredPluginSample {
    // Correct: FunctionNaming, FunctionParameterNaming, VariableNaming
    fun validFunctionName(validParameter: Int): Int {
        val validLocal = validParameter + 1
        return validLocal
    }
}

// Correct: ClassNaming
class ValidClassName {
    fun keepsClassNonEmpty() = Unit
}

// Rule: EmptyDefaultConstructor
class EmptyConstructor(

) {
    fun keepsClassNonEmpty() = Unit
}

// Rule: EmptyClassBlock
class EmptyClass {
}

// Rule: ClassNaming
class invalid_class_name {
    fun keepsClassNonEmpty() = Unit
}

// Rule: LongParameterList
class TooManyConstructorParameters(
    val first: Int,
    val second: Int,
    val third: Int,
    val fourth: Int,
    val fifth: Int,
    val sixth: Int,
    val seventh: Int,
    val eighth: Int,
    val ninth: Int,
    val tenth: Int,
    val eleventh: Int,
    val twelfth: Int,
    val thirteenth: Int,
)

// Correct: FunctionNaming
fun validTopLevelFunctionName() = Unit

// Rule: FunctionNaming
fun InvalidFunctionName() = Unit

// Correct: FunctionParameterNaming
fun validParameterName(validParameter: Int) = validParameter

// Rule: FunctionParameterNaming
fun invalidParameterName(InvalidParameter: Int) = InvalidParameter

// Correct: VariableNaming
fun validVariableName() {
    val validVariable = 1
    println(validVariable)
}

// Rule: VariableNaming
fun invalidVariableName() {
    val InvalidVariable = 1
    println(InvalidVariable)
}

// Correct: LongParameterList
fun allowedParameterCount(
    first: Int,
    second: Int,
    third: Int,
    fourth: Int,
    fifth: Int,
    sixth: Int,
    seventh: Int,
    eighth: Int,
) = first + second + third + fourth + fifth + sixth + seventh + eighth

// Rule: LongParameterList
fun tooManyParameters(
    first: Int,
    second: Int,
    third: Int,
    fourth: Int,
    fifth: Int,
    sixth: Int,
    seventh: Int,
    eighth: Int,
    ninth: Int,
) = first + second + third + fourth + fifth + sixth + seventh + eighth + ninth

// Correct: ComplexCondition
fun allowedConditionCount(first: Boolean, second: Boolean, third: Boolean): Boolean {
    return first && second && third
}

// Rule: ComplexCondition
fun complexCondition(
    first: Boolean,
    second: Boolean,
    third: Boolean,
    fourth: Boolean,
    fifth: Boolean,
    sixth: Boolean,
    seventh: Boolean,
): Boolean {
    return first && second && third && fourth && fifth && sixth && seventh
}

// Correct: NestedBlockDepth
fun allowedNestedBlockDepth(first: Boolean, second: Boolean, third: Boolean, fourth: Boolean) {
    if (first) {
        if (second) {
            if (third) {
                if (fourth) {
                    println("allowed depth")
                }
            }
        }
    }
}

// Rule: NestedBlockDepth
fun nestedBlockDepth(first: Boolean, second: Boolean, third: Boolean, fourth: Boolean, fifth: Boolean) {
    if (first) {
        if (second) {
            if (third) {
                if (fourth) {
                    if (fifth) {
                        println("too deep")
                    }
                }
            }
        }
    }
}

// Correct: EmptyFunctionBlock
fun nonEmptyFunctionBlock() {
    println("not empty")
}

// Rule: EmptyFunctionBlock
fun emptyFunctionBlock() {
}

// Rules: EmptyIfBlock, EmptyElseBlock
fun emptyIfAndElseBlock(flag: Boolean) {
    if (flag) {
    } else {
    }
}

// Rules: EmptyForBlock, EmptyWhileBlock, EmptyDoWhileBlock
fun emptyLoopBlocks(items: List<Int>) {
    for (item in items) {
    }
    while (items.isNotEmpty()) {
    }
    do {
    } while (false)
}

// Correct: EmptyCatchBlock allows ignored exception names
fun allowedEmptyCatchBlock() {
    try {
        println("work")
    } catch (ignored: Exception) {
    }
}

// Rules: EmptyTryBlock, EmptyCatchBlock, EmptyFinallyBlock
fun emptyTryCatchFinallyBlock() {
    try {
    } catch (exception: Exception) {
    } finally {
    }
}

// Correct: ThrowingExceptionsWithoutMessageOrCause
fun throwingExceptionWithMessage() {
    throw IllegalArgumentException("message")
}

// Rule: ThrowingExceptionsWithoutMessageOrCause
fun throwingExceptionWithoutMessageOrCause() {
    throw IllegalArgumentException()
}

// Correct: TooGenericExceptionThrown
fun specificExceptionThrown() {
    throw IllegalStateException("specific")
}

// Rule: TooGenericExceptionThrown
fun tooGenericExceptionThrown() {
    throw Exception("generic")
}

// Rule: PrintStackTrace
fun printStackTrace(exception: Exception) {
    exception.printStackTrace()
    IllegalStateException("direct call").printStackTrace()
}

// Rule: ReturnFromFinally
fun returnFromFinally(): Int {
    try {
        return 1
    } finally {
        return 2
    }
}

// Correct: MagicNumber ignores configured numbers
fun ignoredMagicNumber(): Int = 2

// Rule: MagicNumber
fun magicNumber(): Int {
    val value = 42
    return value
}

// Rule: ForbiddenComment
// TODO: this marker is forbidden by the project detekt config
fun forbiddenCommentMarker() = Unit

// Rule: MaxLineLength
val lineThatIsIntentionallyLongForMaxLineLength = "This string intentionally makes the line longer than one hundred and twenty characters so that MaxLineLength is reported"

// Correct: VarCouldBeVal
fun mutableVariableIsReassigned(): Int {
    var value = 1
    value += 1
    return value
}

// Rule: VarCouldBeVal
fun varCouldBeVal(): Int {
    var value = 1
    return value
}

// Rule: WildcardImport
fun wildcardImportUsage(input: File): String = input.name
