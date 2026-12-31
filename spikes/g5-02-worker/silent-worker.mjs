// Inert real Worker closes silently; only the client timeout can observe it.
self.onmessage=()=>self.close();
