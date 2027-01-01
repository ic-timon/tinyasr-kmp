package top.aporia.tinyasr.internal.jni

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_SHORT
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.io.InputStream

/** Windows-only JDK25 development projection. No defaultLookup, no
 * jnidispatch, no process-wide DLL search or JVM property changes. */
internal object WindowsAdmission {
    private val NULL = MemorySegment.NULL
    private val linker = Linker.nativeLinker()
    // Windows has already loaded kernel32 to start the ordinary trusted JVM.
    // Loaded-module/KnownDLL lookup precedes ordinary filesystem search.
    private val kernel = SymbolLookup.libraryLookup("kernel32.dll", Arena.global())
    private fun call(symbol: MemorySegment, result: ValueLayout, vararg args: Any): Any {
        val layouts = args.map { if (it is MemorySegment) ADDRESS else JAVA_INT }.toTypedArray()
        return linker.downcallHandle(symbol, FunctionDescriptor.of(result, *layouts)).invokeWithArguments(*args)
    }
    private fun k(name: String, result: ValueLayout, vararg args: Any) = try {
        call(kernel.findOrThrow(name), result, *args)
    } catch(t:Throwable) {
        System.err.println("Windows FFM kernel invocation failed: "+name+" "+t.javaClass.simpleName)
        throw t
    }
    private fun ptr(name: String, vararg args: Any) = k(name, ADDRESS, *args) as MemorySegment
    private fun int(name: String, vararg args: Any) = k(name, JAVA_INT, *args) as Int
    private fun valid(h: MemorySegment) = h.address() != 0L && h.address() != -1L
    private fun Arena.w(value: String): MemorySegment {
        require(!value.contains('\u0000'))
        val bytes = value.toByteArray(Charsets.UTF_16LE)
        return allocate((bytes.size + 2).toLong(), 2).also { MemorySegment.copy(bytes, 0, it, JAVA_BYTE, 0, bytes.size) }
    }
    private fun Arena.text(fn: (MemorySegment, Int) -> Int): String {
        val p = allocate(65536, 2)
        val n = fn(p, 32768)
        require(n in 1..32767) { "native path unavailable" }
        return p.asSlice(0, n.toLong()*2).toArray(JAVA_BYTE).toString(Charsets.UTF_16LE)
    }
    private fun Arena.modulePath(h: MemorySegment) = text { p, n -> int("GetModuleFileNameW", h, p, n) }
    private fun normalized(value: String): String = value.removePrefix("\\\\?\\").replace('/', '\\')
    private fun same(a: String, b: String) = normalized(a).equals(normalized(b), ignoreCase = true)
    private fun Arena.proc(h: MemorySegment, name: String): MemorySegment {
        val p = allocateFrom(name)
        return ptr("GetProcAddress", h, p).also { require(valid(it)) { "required OS export missing" } }
    }
    private fun close(h: MemorySegment) { require(int("CloseHandle", h)!=0) { "native handle close" } }
    private const val SYSTEM32 = 0x800
    private const val READ_CONTROL = 0x20000
    private const val READ_ATTRIBUTES = 0x80
    private const val DIR = 0x10
    private const val REPARSE = 0x400
    private const val BACKUP_SEMANTICS = 0x02000000
    private const val OPEN_REPARSE_POINT = 0x00200000
    private const val TRUSTED_INSTALLER = "S-1-5-80-956008885-3418522649-1831038044-1853292631-2271478464"
    private const val SYSTEM = "S-1-5-18"
    private const val ADMIN = "S-1-5-32-544"

    private class Security(private val arena: Arena, private val advapi: MemorySegment) {
        private fun a(name:String,result:ValueLayout,vararg args:Any) = try {
            call(arena.proc(advapi,name),result,*args)
        } catch(t:Throwable) {
            System.err.println("Windows FFM security invocation failed: "+name+" "+t.javaClass.simpleName)
            throw t
        }
        private fun ai(name:String,vararg args:Any) = a(name,JAVA_INT,*args) as Int
        private fun sidString(sid:MemorySegment):String {
            require(valid(sid) && ai("IsValidSid",sid)!=0) { "invalid SID" }
            val output=arena.allocate(ADDRESS)
            require(ai("ConvertSidToStringSidW",sid,output)!=0) { "SID conversion failed" }
            val value=output.get(ADDRESS,0)
            try {
                val view=value.reinterpret(512)
                var n=0
                while(n<256 && view.getAtIndex(JAVA_SHORT,n.toLong()).toInt()!=0) n++
                require(n in 1..255)
                return view.asSlice(0,n.toLong()*2).toArray(JAVA_BYTE).toString(Charsets.UTF_16LE)
            } finally { ptr("LocalFree",value) }
        }
        val user: String
        init {
            val tokenSlot=arena.allocate(ADDRESS)
            require(ai("OpenProcessToken",ptr("GetCurrentProcess"),8,tokenSlot)!=0) { "token unavailable" }
            val token=tokenSlot.get(ADDRESS,0)
            try {
                val needed=arena.allocate(JAVA_INT)
                ai("GetTokenInformation",token,1,NULL,0,needed)
                val size=needed.get(JAVA_INT,0)
                require(size in 16..65536)
                val info=arena.allocate(size.toLong(),8)
                require(ai("GetTokenInformation",token,1,info,size,needed)!=0)
                user=sidString(info.get(ADDRESS,0))
                val elevation=arena.allocate(JAVA_INT)
                require(ai("GetTokenInformation",token,20,elevation,4,needed)!=0)
                val adminSid=arena.allocate(ADDRESS)
                require(ai("ConvertStringSidToSidW",arena.w(ADMIN),adminSid)!=0)
                val sid=adminSid.get(ADDRESS,0)
                try {
                    val member=arena.allocate(JAVA_INT)
                    require(ai("CheckTokenMembership",NULL,sid,member)!=0)
                    System.err.println("Windows token elevated="+(elevation.get(JAVA_INT,0)!=0)+
                        " adminMember="+(member.get(JAVA_INT,0)!=0))
                } finally { ptr("LocalFree",sid) }
            } finally { close(token) }
        }
        private val trusted get()=setOf(user,SYSTEM,ADMIN,TRUSTED_INSTALLER)
        fun verify(h:MemorySegment, exclusive:Boolean) {
            val owner=arena.allocate(ADDRESS); val dacl=arena.allocate(ADDRESS); val sd=arena.allocate(ADDRESS)
            require(ai("GetSecurityInfo",h,1,5,owner,NULL,dacl,NULL,sd)==0) { "ACL unavailable" }
            try {
                require(sidString(owner.get(ADDRESS,0)) in trusted) { "untrusted directory/file owner" }
                val acl=dacl.get(ADDRESS,0)
                require(valid(acl)) { "null DACL" }
                val head=acl.reinterpret(8)
                val size=head.get(JAVA_SHORT,2).toInt() and 65535
                val count=head.get(JAVA_SHORT,4).toInt() and 65535
                require(size in 8..65535 && count<=1024)
                val view=acl.reinterpret(size.toLong())
                var offset=8L
                repeat(count) {
                    require(offset+8<=size)
                    val type=view.get(JAVA_BYTE,offset).toInt() and 255
                    val flags=view.get(JAVA_BYTE,offset+1).toInt() and 255
                    val length=view.get(JAVA_SHORT,offset+2).toInt() and 65535
                    require(length>=16 && offset+length<=size && type in 0..1) { "unsupported ACL entry" }
                    val mask=view.get(JAVA_INT,offset+4)
                    // Inherit-only ACEs don't grant access to this object. Newly
                    // created child gets its own protected explicit DACL.
                    if(type==0 && flags and 8==0) {
                        val sid=sidString(view.asSlice(offset+8,length.toLong()-8))
                        // Ancestor creation in sibling names can be harmless:
                        // every existing component is held against deletion;
                        // disallow any permission to mutate existing objects,
                        // metadata/security, or delete children. Private child
                        // and file permit no nontrusted writer whatsoever.
                        val readable=0xa01200a9.toInt() or if(exclusive) 0 else 6
                        require(sid in trusted || mask and readable.inv()==0) { "untrusted ACL writer" }
                    }
                    offset+=length
                }
                require(offset<=size)
            } finally { ptr("LocalFree",sd.get(ADDRESS,0)) }
        }
        fun createDirectory(path:Path) {
            val desc=arena.allocate(ADDRESS)
            val sddl="D:P(A;OICI;FA;;;$user)(A;OICI;FA;;;SY)(A;OICI;FA;;;BA)"
            require(ai("ConvertStringSecurityDescriptorToSecurityDescriptorW",arena.w(sddl),1,desc,NULL)!=0)
            val d=desc.get(ADDRESS,0)
            try {
                val sa=arena.allocate(24,8)
                sa.set(JAVA_INT,0,24);sa.set(ADDRESS,8,d);sa.set(JAVA_INT,16,0)
                require(int("CreateDirectoryW",arena.w(path.toString()),sa)!=0) { "exclusive directory creation failed" }
            } finally { ptr("LocalFree",d) }
        }
    }

    private fun Arena.hold(path:Path, dir:Boolean, security:Security, exclusive:Boolean):MemorySegment {
        val handle=ptr("CreateFileW",w(path.toString()),READ_CONTROL or READ_ATTRIBUTES,if(dir) 3 else 1,
            NULL,3,BACKUP_SEMANTICS or OPEN_REPARSE_POINT,NULL)
        require(valid(handle)) { "no-follow open failed" }
        try {
            require(int("GetFileType",handle)==1) {"not disk object"}
            val attrs=allocate(8,4)
            require(int("GetFileInformationByHandleEx",handle,9,attrs,8)!=0)
            val flags=attrs.get(JAVA_INT,0)
            require(flags and REPARSE==0 && (flags and DIR!=0)==dir) { "unexpected reparse or object type" }
            val actual=text { p,n -> int("GetFinalPathNameByHandleW",handle,p,n,0) }
            require(same(actual,path.toString())) { "path identity mismatch" }
            security.verify(handle,exclusive)
            return handle
        } catch(t:Throwable) {
            val reason=when(t.message) {
                "not disk object","unexpected reparse or object type","path identity mismatch",
                "ACL unavailable","untrusted directory/file owner","null DACL","unsupported ACL entry","untrusted ACL writer" -> t.message
                else -> t.javaClass.simpleName
            }
            System.err.println("Windows FFM held object rejected: "+reason)
            close(handle);throw t
        }
    }

    fun load(root:Path, manifest:RuntimeManifest, source:InputStream) = Arena.ofConfined().use { a ->
        with(a) {
            System.err.println("Windows FFM entered OS admission")
            val system=text { p,n -> int("GetSystemDirectoryW",p,n) }
            System.err.println("Windows FFM system directory obtained")
            val kernelHandle=ptr("GetModuleHandleW",w("kernel32.dll"))
            require(valid(kernelHandle) && same(modulePath(kernelHandle),"$system\\kernel32.dll")) { "system bootstrap module mismatch" }
            System.err.println("Windows FFM kernel module path verified")
            require(proc(kernelHandle,"GetSystemDirectoryW").address()==kernel.findOrThrow("GetSystemDirectoryW").address())
            System.err.println("Windows FFM system bootstrap verified")
            val advapi=ptr("LoadLibraryExW",w("$system\\advapi32.dll"),NULL,SYSTEM32)
            require(valid(advapi) && same(modulePath(advapi),"$system\\advapi32.dll"))
            System.err.println("Windows FFM system security module verified")
            try {
                val sec=Security(this,advapi)
                require(root.isAbsolute && root.normalize()==root && Regex("^[A-Za-z]:\\\\$").matches(root.root.toString())) { "not absolute local drive path" }
                val drive=root.root.toString()
                require(int("GetDriveTypeW",w(drive))==3) { "not fixed local drive" }
                // Validate lexical component names before any nested native open.
                for(part in root) {
                    val name=part.toString()
                    require(!name.endsWith(".") && !name.endsWith(" ") &&
                        !Regex("(?i)^(CON|PRN|AUX|NUL|CONIN[$]|CONOUT[$]|COM[1-9¹²³]|LPT[1-9¹²³])(?:[.].*)?$").matches(name)) {
                        "unsupported path component"
                    }
                }
                val fs=allocate(64,2)
                require(int("GetVolumeInformationW",w(drive),NULL,0,NULL,NULL,NULL,fs,32)!=0 &&
                    fs.getString(0,Charsets.UTF_16LE).equals("NTFS",true)) { "not NTFS" }
                System.err.println("Windows FFM fixed NTFS drive verified")
                val held=mutableListOf<MemorySegment>()
                var directory:Path?=null
                var file:Path?=null
                var mapped=false
                var fileHold:MemorySegment?=null
                var childHold:MemorySegment?=null
                try {
                    var current=root.root
                    held+=hold(current,true,sec,false)
                    for(part in root) {current=current.resolve(part);held+=hold(current,true,sec,false)}
                    // All ancestors now held and non-reparse. Only then query
                    // nested volume identity (avoid traversing a mounted share).
                    val volume=text { p,n -> if(int("GetVolumePathNameW",w(root.toString()),p,n)!=0) {
                        var len=0;while(len<n && p.getAtIndex(JAVA_SHORT,len.toLong()).toInt()!=0)len++;len
                    } else 0 }
                    require(same(volume,drive)) { "nested volume differs" }
                    System.err.println("Windows FFM ancestor handles and ACL verified")
                    val child=root.resolve("tinyasr-ffm-"+java.util.UUID.randomUUID())
                    sec.createDirectory(child)
                    directory=child
                    childHold=hold(child,true,sec,true)
                    val dll=child.resolve("tinyasr-jni.dll")
                    val digest=MessageDigest.getInstance("SHA-256")
                    Files.newOutputStream(dll,CREATE_NEW,WRITE).use { out ->
                        file=dll
                        var total=0
                        val data=ByteArray(65536)
                        while(true) {
                            val n=source.read(data)
                            if(n<0)break
                            require(n>0 && n<=manifest.size-total)
                            total+=n;digest.update(data,0,n);out.write(data,0,n)
                        }
                        require(total==manifest.size && digest.digest().toHexString()==manifest.sha256) {"DLL digest/size mismatch"}
                    }
                    fileHold=hold(dll,false,sec,true)
                    val bytes=Files.readAllBytes(dll)
                    require(bytes.size==manifest.size && MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()==manifest.sha256)
                    val pe=java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    require(bytes.size>=256 && pe.getShort(0).toInt()==0x5a4d)
                    val offset=pe.getInt(60)
                    require(offset in 64..bytes.size-26 && pe.getInt(offset)==0x4550 &&
                        pe.getShort(offset+4).toInt()==0x8664 && pe.getShort(offset+22).toInt() and 0x2000!=0 &&
                        pe.getShort(offset+24).toInt()==0x20b) {"DLL architecture mismatch"}
                    System.err.println("Windows FFM private file digest and PE verified")
                    // No already-loaded TinyASR module with this basename.
                    require(!valid(ptr("GetModuleHandleW",w("tinyasr-jni.dll")))) { "unexpected preloaded runtime" }
                    // Existing process/JDK native state is trusted, but ordinary
                    // search paths are not used for this new load.
                    val nativeRuntime=ptr("GetModuleHandleW",w("vcruntime140.dll"))
                    if(valid(nativeRuntime)) {
                        val module=modulePath(nativeRuntime)
                        require(same(module,"$system\\vcruntime140.dll") ||
                            same(module,Path.of(System.getProperty("java.home"),"bin","vcruntime140.dll").toString())) {
                            "unexpected preloaded runtime dependency"
                        }
                    }
                    val handle=ptr("LoadLibraryExW",w(dll.toString()),NULL,SYSTEM32)
                    require(valid(handle)) { "restricted DLL load failed" }
                    mapped=true
                    require(same(modulePath(handle),dll.toString())) {"unexpected DLL module path"}
                    // JNI registration of the already-loaded exact module;
                    // no second on-disk dependency search is needed.
                    try {
                        System.load(dll.toString())
                        check(JniBindings.version()==10) {"unexpected ABI"}
                        System.err.println("Windows FFM restricted load and ABI verified")
                    } finally { int("FreeLibrary",handle) }
                } finally {
                    try {
                        fileHold?.let(::close)
                        // Only remove exact file while its checked private
                        // directory remains held. If ownership not established,
                        // retain scratch rather than delete an uncertain path.
                        if(!mapped && childHold!=null && file!=null) Files.deleteIfExists(file)
                    } finally {
                        try {
                            childHold?.let(::close)
                            if(!mapped && childHold!=null && directory!=null) Files.deleteIfExists(directory)
                        } finally {
                            var failure:Throwable?=null
                            held.asReversed().forEach { handle ->
                                try { close(handle) } catch(t:Throwable) {
                                    if(failure==null) failure=t else failure?.addSuppressed(t)
                                }
                            }
                            failure?.let { throw it }
                        }
                    }
                    // Windows keeps the linked image mapped; mapped extraction
                    // belongs to this ephemeral process and is not reused.
                }
            } finally { int("FreeLibrary",advapi) }
        }
    }
}
