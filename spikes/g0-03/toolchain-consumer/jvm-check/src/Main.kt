import spike.stubValue
fun main() {
    check(stubValue() == 42)
    println("G0 consumer returned 42")
}
