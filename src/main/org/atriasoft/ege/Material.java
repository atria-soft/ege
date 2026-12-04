package org.atriasoft.ege;

import java.util.concurrent.atomic.AtomicLong;

import org.atriasoft.etk.math.Vector3f;

public class Material {
	/** The last stamp given: every material, new or changed, takes the next one, so no two states of any materials share a stamp. */
	private static final AtomicLong STAMP = new AtomicLong();
	/** The stamp of the current state of the material (see {@link #getVersion()}). */
	private long version = Material.STAMP.incrementAndGet();
	// Minimum of the ambient value of the material (default minimum color of the element)
	private Vector3f ambientFactor;
	// Material diffuse his own color (for lights...) 
	private Vector3f diffuseFactor;
	// Reflection of the lights
	private Vector3f specularFactor;
	// Distance of witch the camera must to be to receive the the reflection
	private float shininess;
	public Material(Vector3f ambientFactor, Vector3f diffuseFactor, Vector3f specularFactor, float shininess) {
		this.ambientFactor = ambientFactor;
		this.diffuseFactor = diffuseFactor;
		this.specularFactor = specularFactor;
		this.shininess = shininess;
	}
	public Material() {
		this.ambientFactor = new Vector3f(1,1,1);
		this.diffuseFactor = new Vector3f(0,0,0);
		this.specularFactor = new Vector3f(0,0,0);
		this.shininess = 1.0f;
	}
	/**
	 * The stamp of the current state of this material: taken from a counter shared by all the materials when it is made and at
	 * every change (each setter), so it only grows, and two materials, or two states of one, never have the same. What a drawer
	 * made from a material (the block {@code Material} of the render API) is up to date while the version is the one it saw.
	 * @return the version
	 */
	public long getVersion() {
		return this.version;
	}
	public Vector3f getAmbientFactor() {
		return ambientFactor;
	}
	public void setAmbientFactor(Vector3f ambientFactor) {
		this.ambientFactor = ambientFactor;
		this.version = Material.STAMP.incrementAndGet();
	}
	public Vector3f getDiffuseFactor() {
		return diffuseFactor;
	}
	public void setDiffuseFactor(Vector3f diffuseFactor) {
		this.diffuseFactor = diffuseFactor;
		this.version = Material.STAMP.incrementAndGet();
	}
	public Vector3f getSpecularFactor() {
		return specularFactor;
	}
	public void setSpecularFactor(Vector3f specularFactor) {
		this.specularFactor = specularFactor;
		this.version = Material.STAMP.incrementAndGet();
	}
	public float getShininess() {
		return shininess;
	}
	public void setShininess(float shininess) {
		this.shininess = shininess;
		this.version = Material.STAMP.incrementAndGet();
	}
	
}
