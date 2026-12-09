"""Two-slot research readback ring; one current GL context/owner thread."""
import ctypes as C
import numpy as np


class ReadbackRing:
    def __init__(self, g, max_rows):
        if not 1 <= max_rows <= 4096:
            raise ValueError('invalid row limit')
        I, U, V, Z = C.c_int, C.c_uint, C.c_void_p, C.c_ssize_t
        self.bind = g('glBindBuffer', None, U, U)
        self.allocate = g('glBufferData', None, U, Z, V, U)
        self.read = g('glReadPixels', None, I, I, I, I, U, U, V)
        self.fence = g('glFenceSync', V, U, U)
        self.wait = g('glClientWaitSync', U, V, U, C.c_uint64)
        self.delete_sync = g('glDeleteSync', None, V)
        self.map = g('glMapBufferRange', V, U, Z, Z, U)
        self.unmap = g('glUnmapBuffer', C.c_ubyte, U)
        self.flush = g('glFlush', None)
        self.error = g('glGetError', U)
        self.delete_buffers = g('glDeleteBuffers', None, I, C.POINTER(U))
        self.buffers = (U * 2)()
        self.slots = [None, None]
        self.max_rows = max_rows
        self.last_ticket = 0
        self.poisoned = False
        self.closed = False
        g('glGenBuffers', None, I, C.POINTER(U))(2, self.buffers)
        if not all(self.buffers) or self.error():
            raise RuntimeError('PBO allocation failed; discard context')
        for name in self.buffers:
            self.bind(0x88EB, name)
            self.allocate(0x88EB, max_rows * 16, None, 0x88E1)
        self.bind(0x88EB, 0)
        if self.error():
            raise RuntimeError('PBO storage failed; discard context')

    def submit(self, ticket, rows):
        if self.closed or self.poisoned:
            raise RuntimeError('ring unavailable')
        if not self.last_ticket < ticket <= 2**64 - 1 or not 1 <= rows <= self.max_rows:
            raise ValueError('invalid ticket or geometry')
        if None not in self.slots:
            return False
        i = self.slots.index(None)
        self.last_ticket = ticket
        self.slots[i] = [ticket, rows, None, False]
        self.bind(0x88EB, self.buffers[i])
        self.read(0, 0, 1, rows, 0x1908, 0x1406, None)
        self.slots[i][2] = self.fence(0x9117, 0)
        self.bind(0x88EB, 0)
        self.flush()
        if not self.slots[i][2] or self.error():
            self.poisoned = True
            raise RuntimeError('submission uncertain; discard context')
        return True

    def cancel(self, ticket):
        for slot in self.slots:
            if slot is not None and slot[0] == ticket:
                slot[3] = True
                return True
        return False

    def poll(self):
        if self.closed or self.poisoned:
            raise RuntimeError('ring unavailable')
        completed = []
        for i, slot in enumerate(self.slots):
            if slot is None:
                continue
            ticket, rows, sync, cancelled = slot
            status = self.wait(sync, 0, 0)
            if status == 0x911B:  # GL_TIMEOUT_EXPIRED
                continue
            if status not in (0x911A, 0x911C) or self.error():
                self.poisoned = True
                raise RuntimeError('completion uncertain; discard context')
            result = None
            if not cancelled:
                self.bind(0x88EB, self.buffers[i])
                ptr = self.map(0x88EB, 0, rows * 16, 1)
                if not ptr:
                    self.bind(0x88EB, 0)
                    self.poisoned = True
                    raise RuntimeError('map failed; discard context')
                try:
                    result = np.frombuffer(C.string_at(ptr, rows * 16), dtype=np.float32).reshape(rows, 4).copy()
                finally:
                    ok = self.unmap(0x88EB)
                    self.bind(0x88EB, 0)
                    if not ok or self.error():
                        self.poisoned = True
                        raise RuntimeError('readback invalid; discard context')
            self.delete_sync(sync)
            self.slots[i] = None
            completed.append((ticket, result))
        return completed

    def close(self):
        if self.closed:
            return
        if self.poisoned or any(slot is not None for slot in self.slots):
            raise RuntimeError('live/uncertain transfers; discard context instead')
        self.delete_buffers(2, self.buffers)
        self.closed = True
