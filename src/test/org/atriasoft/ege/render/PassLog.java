package org.atriasoft.ege.render;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.List;

import org.atriasoft.gale.render.CommandEncoder;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.RenderPassEncoder;

/**
 * A frame that writes down what its passes are told about the blend, the pipeline and the draws, and does what the frame it wraps
 * does (the null device counts the draws but keeps no log): {@code pipeline}, {@code blendConstant r g b a} and {@code draw N}, in
 * the order the pass received them.
 */
final class PassLog {
	private PassLog() {
	}

	/**
	 * Wrap a frame.
	 * @param frame the frame
	 * @param log where the lines go
	 * @return a frame to open the passes with
	 */
	static Frame wrap(final Frame frame, final List<String> log) {
		return (Frame) Proxy.newProxyInstance(Frame.class.getClassLoader(), new Class<?>[] { Frame.class }, (proxy, method, args) -> {
			final Object result = PassLog.call(method, frame, args);
			return "encoder".equals(method.getName()) ? PassLog.encoder((CommandEncoder) result, log) : result;
		});
	}

	private static CommandEncoder encoder(final CommandEncoder real, final List<String> log) {
		return (CommandEncoder) Proxy.newProxyInstance(CommandEncoder.class.getClassLoader(), new Class<?>[] { CommandEncoder.class },
				(proxy, method, args) -> {
					final Object result = PassLog.call(method, real, args);
					return "beginPass".equals(method.getName()) ? PassLog.pass((RenderPassEncoder) result, log) : result;
				});
	}

	private static RenderPassEncoder pass(final RenderPassEncoder real, final List<String> log) {
		return (RenderPassEncoder) Proxy.newProxyInstance(RenderPassEncoder.class.getClassLoader(), new Class<?>[] { RenderPassEncoder.class },
				(proxy, method, args) -> {
					switch (method.getName()) {
					case "setPipeline" -> log.add("pipeline");
					case "setBlendConstant" -> log.add("blendConstant " + args[0] + " " + args[1] + " " + args[2] + " " + args[3]);
					case "draw" -> log.add("draw " + args[0]);
					default -> {
					}
					}
					return PassLog.call(method, real, args);
				});
	}

	private static Object call(final java.lang.reflect.Method method, final Object target, final Object[] args) throws Throwable {
		try {
			return method.invoke(target, args);
		} catch (final InvocationTargetException e) {
			throw e.getCause();
		}
	}
}
